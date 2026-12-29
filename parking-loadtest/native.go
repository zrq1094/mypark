package main

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	mqtt "github.com/eclipse/paho.mqtt.golang"
	mqttserver "github.com/mochi-mqtt/server/v2"
	"github.com/mochi-mqtt/server/v2/packets"
	"regexp"
	"strconv"
	"strings"
	"time"
)

type object = map[string]any

var versions = map[string]string{"SIMULATOR": "1.0", "HX": "1.21", "VZ": "1.0", "QY": "4.23"}

func brandName(b string) string {
	if b == "" {
		return "SIMULATOR"
	}
	return b
}
func (c *camera) native() bool { return brandName(c.t.s.Brand) != "SIMULATOR" }
func (t *task) nativeID() string {
	// HX and QY require thirteen epoch digits followed by seven alphanumerics.
	return fmt.Sprintf("%013d%07s", time.Now().UnixMilli(), strconv.FormatUint(t.seq.Add(1)%78364164096, 36))
}
func downTopic(b, sn string) string {
	switch b {
	case "HX":
		return "/device/" + sn + "/get"
	case "QY":
		return "device/plate/" + sn
	case "VZ":
		return "device/" + sn + "/message/down/gpio_out"
	}
	return "parking/" + sn + "/down/+"
}
func upTopic(b, sn, kind string, history bool) string {
	switch b {
	case "HX":
		return "/device/" + sn + "/update"
	case "QY":
		if kind == "DEVICE_ONLINE" {
			return "/serverAll"
		}
		return "aiot/plate/" + sn
	case "VZ":
		base := "device/" + sn + "/message/"
		switch kind {
		case "COMMAND_REPLY":
			return base + "down/gpio_out/reply"
		case "PLATE_RECOGNITION":
			if history {
				return base + "up/ivs_result_offline"
			}
			return base + "up/ivs_result"
		default:
			return "$/" + base + "up/keep_alive"
		}
	}
	return ""
}

func (c *camera) nativePacket(kind string, data object, history bool, id string) []byte {
	sn, b := c.a.serial, c.t.s.Brand
	if id == "" {
		id = c.t.nativeID()
	}
	sent := time.Now().Unix()
	at, mode, offline := sent, "online", 0
	if history {
		at -= 3600
		mode = "offline"
		offline = 1
	}
	out := object{"simulated": true}
	pics := c.t.pics
	switch b {
	case "HX":
		out["devId"], out["msgId"], out["utcTs"] = sn, id, sent
		switch kind {
		case "DEVICE_ONLINE":
			out["cmd"] = "devVerInfo"
			out["mqttVer"] = "1.21"
			out["appVer"] = "SIM-LOAD"
		case "HEARTBEAT":
			out["cmd"] = "heartbeat"
		case "COMMAND_REPLY":
			out["cmd"] = "ioOutputRsp"
			out["status"] = "ok"
		case "PLATE_RECOGNITION":
			body := object{"type": mode, "triggerTime": at, "triggerType": "video", "plateNum": data["plateNo"], "plateColor": "蓝", "inOut": "in"}
			pics.attach(body, "fullPic", "platePic", true)
			out["cmd"], out["content"] = "plateResult", body
		}
	case "QY":
		out["sn"], out["msg_id"], out["utc_ts"] = sn, id, at
		switch kind {
		case "DEVICE_ONLINE":
			out["cmd"] = "camera_register"
			out["pubtopic"] = upTopic(b, sn, "HEARTBEAT", false)
			out["subtopic"] = downTopic(b, sn)
		case "DEVICE_OFFLINE":
			out["cmd"] = "offline"
		case "HEARTBEAT":
			out["cmd"] = "mqtt_herat"
		case "COMMAND_REPLY":
			out["cmd"] = "iooutput_rsp"
			out["status"] = "ok"
			out["type"] = "on"
		case "PLATE_RECOGNITION":
			out["cmd"], out["type"], out["trigger_type"] = "result", mode, "video"
			out["plate_num"], out["plate_val"], out["plate_encryption_state"], out["plate_color"], out["inout"] = data["plateNo"], true, 0, "蓝", "in"
			pics.attach(out, "full_pic", "plate_pic", false)
		}
	case "VZ":
		out["sn"], out["id"], out["timestamp"], out["version"] = sn, id, sent, "1.0"
		switch kind {
		case "COMMAND_REPLY":
			out["name"], out["code"], out["payload"] = "gpio_out", 200, object{"type": "gpio_out", "body": object{"state_code": 200}}
		case "PLATE_RECOGNITION":
			no, _ := data["plateNo"].(string)
			result := object{"license": base64.StdEncoding.EncodeToString([]byte(no)), "isoffline": offline, "is_encrypted": 0, "is_fake_plate": 0,
				"colorType": 1, "triggerType": 1, "timeStamp": object{"Timeval": object{"sec": at, "usec": 0}}}
			pics.attach(result, "full_image_content", "small_image_content", false)
			out["name"] = "ivs_result"
			out["payload"] = object{"data_type": 0, "AlarmInfoPlate": object{"serialno": sn, "result": object{"PlateResult": result}}}
		default:
			out["name"] = "keep_alive"
			out["payload"] = object{"type": "keep_alive", "body": object{"timestamp": sent}}
		}
	}
	payload, _ := json.Marshal(out)
	return payload
}

// Native commands carry a command ID but no plate/event ID. Only accept one
// fresh, device-scoped OPEN while this camera has a single pending request.
var nativeKey = regexp.MustCompile("^[0-9]{13}[a-zA-Z0-9]{7}$")

func (c *camera) nativeCommand(msg mqtt.Message) {
	if msg.Topic() != downTopic(c.t.s.Brand, c.a.serial) {
		return
	}
	entry, ok := c.pending.Load("native")
	if !ok {
		return
	}
	w := entry.(*gateWaiter)
	var d struct {
		Cmd, MsgId, Action, Sn, Name, Id, Version string
		QyID                                      string `json:"msg_id"`
		Ionum                                     int
		GpioData                                  struct{ IoNum, Action string }
		Payload                                   struct {
			Body struct {
				Io    *int
				Value int
			}
		}
	}
	if json.Unmarshal(msg.Payload(), &d) != nil {
		return
	}
	var id string
	switch c.t.s.Brand {
	case "HX":
		if d.Cmd != "ioOutput" || d.GpioData.IoNum != "io1" || d.GpioData.Action != "on" {
			return
		}
		id = d.MsgId
	case "QY":
		if d.Cmd != "iooutput" || d.Ionum != 1 || d.Action != "on" {
			return
		}
		id = d.QyID
	case "VZ":
		v := d.Payload.Body
		if d.Version != "1.0" || d.Sn != c.a.serial || d.Name != "gpio_out" || v.Io == nil || *v.Io != 0 || v.Value != 2 {
			return
		}
		id = d.Id
	}
	if !nativeKey.MatchString(id) {
		return
	}
	ts, _ := strconv.ParseInt(id[:13], 10, 64)
	now := time.Now()
	if ts < w.since || ts < now.UnixMilli()-5000 || ts > now.UnixMilli()+3000 {
		return
	}
	if c.recent == nil {
		c.recent = map[string]int64{}
	}
	for k, v := range c.recent {
		if now.UnixMilli()-v > 6000 {
			delete(c.recent, k)
		}
	}
	if _, dup := c.recent[id]; dup {
		return
	}
	c.recent[id] = ts
	select {
	case w.reply <- gateReply{id, now}:
	default:
	}
}

// The isolated broker never contacts the parking server. It responds only to
// recognition packets on its own authenticated device topics.
func localNativeGates(s *mqttserver.Server) error {
	for i, brand := range []string{"HX", "VZ", "QY"} {
		filter := upTopic(brand, "+", "PLATE_RECOGNITION", false)
		err := s.Subscribe(filter, i+2, func(_ *mqttserver.Client, _ packets.Subscription, p packets.Packet) {
			var d struct {
				DevId, Cmd, Sn, Name, Type string
				Content                    struct{ Type, PlateNum string }
				Plate                      string `json:"plate_num"`
			}
			if json.Unmarshal(p.Payload, &d) != nil {
				return
			}
			sn := d.Sn
			id := fmt.Sprintf("%013d%s", time.Now().UnixMilli(), randomID(4)[:7])
			out := object{}
			switch brand {
			case "HX":
				if d.Cmd != "plateResult" || d.Content.Type != "online" || d.Content.PlateNum == "" {
					return
				}
				sn = d.DevId
				out = object{"cmd": "ioOutput", "msgId": id, "utcTs": time.Now().Unix(), "gpioData": object{"ioNum": "io1", "action": "on"}}
			case "QY":
				if d.Cmd != "result" || d.Type != "online" || d.Plate == "" {
					return
				}
				out = object{"cmd": "iooutput", "msg_id": id, "utc_ts": time.Now().Unix(), "ionum": 1, "action": "on"}
			case "VZ":
				if d.Name != "ivs_result" {
					return
				}
				out = object{"name": "gpio_out", "version": "1.0", "timestamp": time.Now().Unix(), "id": id, "sn": sn, "payload": object{"type": "gpio_out", "body": object{"io": 0, "value": 2, "delay": 500}}}
			}
			if !strings.HasPrefix(sn, "SIM-LOAD-") || p.TopicName != upTopic(brand, sn, "PLATE_RECOGNITION", false) {
				return
			}
			b, _ := json.Marshal(out)
			s.Publish(downTopic(brand, sn), b, false, 1)
		})
		if err != nil {
			return err
		}
	}
	return nil
}
