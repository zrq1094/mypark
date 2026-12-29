package main

import (
	"context"
	"encoding/json"
	"mrparking/loadtest/hostmon"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestNative(t *testing.T) {
	for _, brand := range []string{"HX", "VZ", "QY"} {
		t.Run(brand, func(t *testing.T) {
			for _, mode := range []string{"gate", "live", "history", "heartbeat"} {
				c := base()
				c.Brand = brand
				c.Mode = mode
				c.Picture = "small"
				if mode == "heartbeat" {
					c.Picture = "none"
				}
				r := StartRequest{Config: c}
				a, e := r.prepare()
				if e != nil {
					t.Fatal(e)
				}
				pics, e := r.pictures()
				if e != nil {
					t.Fatal(e)
				}
				job := newTask(c)
				job.pics = pics
				go job.run(a)
				s := result(t, job)
				if s.Failed != 0 || s.Ack != c.total() || s.Done != c.total() || s.NativeReplies != s.Gates || (mode == "gate" && s.Gates != s.Total) || s.Passages != 0 || s.Images != s.Ack*pics.count || s.ImageBytes != int64(s.Ack*pics.bytes) {
					t.Fatal(s.Logs, s.Images, s.NativeReplies)
				}
			}
		})
	}
}

func TestPacketFixtures(t *testing.T) {
	for _, brand := range []string{"HX", "VZ", "QY"} {
		c := base()
		c.Brand = brand
		c.Picture = "small"
		job := newTask(c)
		defer job.cancel()
		job.pics, _ = StartRequest{Config: c}.pictures()
		cam := camera{t: job, a: account{serial: "SIM-LOAD-001"}}
		for _, k := range []string{"DEVICE_ONLINE", "HEARTBEAT", "PLATE_RECOGNITION", "HISTORY", "COMMAND_REPLY"} {
			kind := k
			hist := k == "HISTORY"
			if hist {
				kind = "PLATE_RECOGNITION"
			}
			id := job.nativeID()
			if !nativeKey.MatchString(id) {
				t.Fatal(id)
			}
			raw := cam.nativePacket(kind, object{"plateNo": "湘A12345"}, hist, id)
			topic := upTopic(brand, cam.a.serial, kind, hist)
			if !json.Valid(raw) || !strings.Contains(string(raw), id) {
				t.Fatal("invalid envelope")
			}
			if dir := os.Getenv("MR_FIXTURES"); dir != "" {
				if err := os.WriteFile(filepath.Join(dir, brand+"-"+k+".txt"), []byte(topic+"\n"+string(raw)), 0600); err != nil {
					t.Fatal(err)
				}
			}
		}
	}
}

func TestPictureValidation(t *testing.T) {
	r := StartRequest{Config: base()}
	r.Brand = "VZ"
	r.Picture = "hd"
	img, e := r.pictures()
	if e != nil || img.count != 2 {
		t.Fatal(e)
	}
	t.Log("HD image bytes", img.bytes)
	r.Picture = "custom"
	for _, bad := range []string{"", "abcd", "xxx!", img.full[:len(img.full)-8]} {
		r.FullImage = bad
		if _, err := r.pictures(); err == nil {
			t.Fatal("invalid image accepted")
		}
	}
	r.FullImage = img.full
	r.PlateImage = img.plate
	if p, err := r.pictures(); err != nil || p.bytes != img.bytes {
		t.Fatal(err)
	}
	r.Concurrent = 10000
	if _, err := r.pictures(); err == nil {
		t.Fatal("excessive batch")
	}
}

func TestCollector(t *testing.T) {
	srv, pair, e := hostmon.Collector()
	if e != nil {
		t.Fatal(e)
	}
	listener, e := net.Listen("tcp", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	go srv.ServeTLS(listener, "", "")
	defer srv.Close()
	c := base()
	c.Monitor = "remote"
	c.MonitorHost = "127.0.0.1"
	c.MonitorPort = listener.Addr().(*net.TCPAddr).Port
	r := StartRequest{Config: c, Pair: pair}
	reader, first, e := r.monitor(context.Background())
	if e != nil {
		t.Fatal(e)
	}
	j := newTask(c)
	j.reader = reader
	j.prev = first
	go j.run(generate(c.Cameras))
	s := result(t, j)
	if !s.Host.Valid || s.Host.TotalMB == 0 || s.Host.CPU < 0 || s.Host.CPU > 100 {
		t.Fatal(s.Host)
	}
	t.Logf("sample CPU %.1f memory %.1f", s.Host.CPU, s.Host.Memory)
	b, _ := json.Marshal(s)
	if strings.Contains(string(b), pair) {
		t.Fatal("secret persisted")
	}
	for _, i := range []int{0, 70} {
		replacement := "0"
		if pair[i] == '0' {
			replacement = "1"
		}
		r.Pair = pair[:i] + replacement + pair[i+1:]
		if _, _, e := r.monitor(context.Background()); e == nil {
			t.Fatal("wrong code accepted")
		}
	}
}

func TestLocalMonitorAPI(t *testing.T) {
	const host = "127.0.0.1:18764"
	a := app{quit: make(chan struct{})}
	req := httptest.NewRequest(http.MethodPost, "http://"+host+"/api/monitor", strings.NewReader(`{"Monitor":"local"}`))
	req.Header.Set("X-MR-Load", "1")
	req.Header.Set("Origin", "http://"+host)
	w := httptest.NewRecorder()
	a.handler(host).ServeHTTP(w, req)
	var sample resources
	if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &sample) != nil || !sample.Valid || sample.TotalMB < 1 {
		t.Fatal(w.Code, w.Body.String())
	}
}
