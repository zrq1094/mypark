package main

import (
	"bytes"
	"encoding/base64"
	"errors"
	"fmt"
	"image"
	"image/color"
	"image/jpeg"
	_ "image/png"
)

type images struct {
	full, plate  string
	bytes, count int
}

func (p images) attach(dst object, full, plate string, length bool) {
	if p.full != "" {
		dst[full] = p.full
		if length {
			dst[full+"Len"] = len(p.full)
		}
	}
	if p.plate != "" {
		dst[plate] = p.plate
		if length {
			dst[plate+"Len"] = len(p.plate)
		}
	}
}

// A deterministic JPEG test chart avoids transferring personal images.
func testChart(width, height int) string {
	img := image.NewRGBA(image.Rect(0, 0, width, height))
	for y := 0; y < height; y++ {
		for x := 0; x < width; x++ {
			v := uint8((x*7 + y*3) % 32)
			col := color.RGBA{40 + v, 75 + v, 120 + v, 255}
			if y < height/3 {
				col = color.RGBA{uint8(240 - x*192/width), uint8(70 + x*135/width), v + 152, 255}
			}
			if y > height/2 && y < height*4/5 && (x*20/width)%2 == 0 {
				col = color.RGBA{225, 238, 254, 255}
			}
			img.SetRGBA(x, y, col)
		}
	}
	var buf bytes.Buffer
	jpeg.Encode(&buf, img, &jpeg.Options{Quality: 84})
	return base64.StdEncoding.EncodeToString(buf.Bytes())
}
func (r StartRequest) pictures() (images, error) {
	p := images{}
	switch r.Picture {
	case "", "none":
		return p, nil
	case "small":
		p.full = testChart(640, 360)
		p.plate = testChart(192, 64)
	case "hd":
		p.full = testChart(1920, 1080)
		p.plate = testChart(320, 96)
	case "custom":
		p.full = r.FullImage
		p.plate = r.PlateImage
	default:
		return p, errors.New("未知的图片模式")
	}
	if r.Mode == "heartbeat" {
		return p, errors.New("心跳不携带图片，请选择识别或通行场景")
	}
	for _, s := range []string{p.full, p.plate} {
		if s == "" {
			continue
		}
		raw, err := base64.StdEncoding.DecodeString(s)
		if err != nil || len(raw) > 2<<20 || base64.StdEncoding.EncodeToString(raw) != s {
			return p, errors.New("每张抓拍图片必须在 2 MiB 以内")
		}
		cfg, format, err := image.DecodeConfig(bytes.NewReader(raw))
		if err != nil || (format != "jpeg" && format != "png") || cfg.Width < 1 || cfg.Height < 1 || cfg.Width > 8192 || cfg.Height > 8192 || cfg.Height*cfg.Width > 20000000 {
			return p, errors.New("只支持有效的 JPEG 或 PNG，单边不超过 8192，最多 2000 万像素")
		}
		if _, _, err := image.Decode(bytes.NewReader(raw)); err != nil {
			return p, errors.New("图片不完整，无法解码")
		}
		p.bytes += len(raw)
		p.count++
	}
	if p.count == 0 {
		return p, errors.New("请至少选择一张全景图或车牌图")
	}
	payload := len(p.full) + len(p.plate)
	if brandName(r.Brand) == "SIMULATOR" && payload+1024 > 245760 {
		return p, errors.New("标准协议单包限制 240 KiB，请切换原生协议或缩小图片")
	}
	if maxBatch := (128 << 20) / payload; r.width(r.Rounds) > maxBatch {
		return p, fmt.Errorf("本批图片编码后超过 128 MiB，请将并发降至 %d 或更换小图", maxBatch)
	}
	return p, nil
}
