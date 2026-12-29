package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	mqtt "github.com/eclipse/paho.mqtt.golang"
	"sync"
	"time"
)

type camera struct {
	recent          map[string]int64
	a               account
	t               *task
	client          mqtt.Client
	timeout         time.Duration
	online, closing bool     // guarded by task.mu
	pending         sync.Map // event ID -> *gateWaiter
}
type gateWaiter struct {
	since int64
	plate string
	reply chan gateReply
}
type gateReply struct {
	id       string
	received time.Time
}
type command struct {
	CommandID, EventID, DeviceSn, Action string
	IssuedAt                             time.Time
	ExpireSeconds                        int
	Data                                 struct{ PlateNo string }
}

func (t *task) dial(ctx context.Context, url string, a account) (*camera, error) {
	cam := &camera{a: a, t: t, timeout: time.Duration(t.s.Timeout) * time.Second}
	opts := mqtt.NewClientOptions().AddBroker(url).SetClientID(a.serial).SetUsername(a.serial).SetPassword(a.password).
		SetProtocolVersion(4).SetAutoReconnect(false).SetCleanSession(true).SetKeepAlive(30 * time.Second).
		SetConnectTimeout(5 * time.Second).SetWriteTimeout(3 * time.Second)
	if t.s.Brand == "QY" || !cam.native() {
		opts.SetBinaryWill(cam.up("status", "DEVICE_OFFLINE", false), cam.packet("DEVICE_OFFLINE", nil, false, ""), 1, false)
	}
	opts.SetConnectionLostHandler(func(_ mqtt.Client, _ error) {
		t.mu.Lock()
		defer t.mu.Unlock()
		if !cam.closing && cam.online {
			cam.online = false
			t.s.Online--
			t.s.Lost++
			if t.s.Lost <= 5 {
				t.logLocked("%s 意外掉线", a.serial)
			}
		}
	})
	cam.client = mqtt.NewClient(opts)
	if tok := cam.client.Connect(); !tok.WaitTimeout(7*time.Second) || tok.Error() != nil {
		return cam, errors.New("连接失败，请检查地址、凭据、TLS 或系统连接资源")
	}
	if t.s.Mode == "gate" {
		topic := downTopic(t.s.Brand, a.serial)
		tok := cam.client.Subscribe(topic, 1, cam.onCommand)
		if !tok.WaitTimeout(cam.timeout) || tok.Error() != nil || tok.(*mqtt.SubscribeToken).Result()[topic] == 128 {
			return cam, errors.New("订阅开闸指令失败，请检查 MQTT 权限")
		}
	}
	// The development ACL permits device-scoped topics but not the shared /serverAll topic.
	kind := "DEVICE_ONLINE"
	if t.s.Brand == "QY" && t.s.Target == "external" {
		kind = "HEARTBEAT"
	}
	if err := cam.send(ctx, "status", kind, nil, false, ""); err != nil {
		return cam, errors.New("上线消息未获确认")
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if !cam.client.IsConnectionOpen() {
		return cam, errors.New("连接已断开")
	}
	cam.online = true
	t.s.Connected++
	t.s.Online++
	t.s.PeakOnline = max(t.s.PeakOnline, t.s.Online)
	return cam, nil
}

func (c *camera) close() {
	t := c.t
	t.mu.Lock()
	c.closing = true
	if c.online {
		t.s.Online--
		c.online = false
	}
	t.mu.Unlock()
	if c.client.IsConnectionOpen() && (t.s.Brand == "QY" || !c.native()) {
		c.client.Publish(c.up("status", "DEVICE_OFFLINE", false), 1, false, c.packet("DEVICE_OFFLINE", nil, false, "")).WaitTimeout(500 * time.Millisecond)
	}
	c.client.Disconnect(100)
}
func (c *camera) up(name, kind string, history bool) string {
	if c.native() {
		return upTopic(c.t.s.Brand, c.a.serial, kind, history)
	}
	return "parking/" + c.a.serial + "/up/" + name
}
func (c *camera) id() string { return fmt.Sprintf("lt-%s-%d", c.t.s.ID, c.t.seq.Add(1)) }
func (c *camera) packet(kind string, data map[string]any, history bool, id string) []byte {
	if c.native() {
		return c.nativePacket(kind, data, history, id)
	}
	if data == nil {
		data = map[string]any{}
	}
	if kind == "PLATE_RECOGNITION" {
		c.t.pics.attach(data, "fullPic", "platePic", true)
	}
	data["simulated"] = true
	if id == "" {
		id = c.id()
	}
	now := time.Now().UTC()
	if history {
		now = now.Add(-time.Hour)
	}
	b, _ := json.Marshal(map[string]any{"eventId": id, "eventType": kind, "brand": "SIMULATOR", "deviceSn": c.a.serial,
		"occurredAt": now.Format("2006-01-02T15:04:05.000Z"), "historical": history, "data": data})
	return b
}
func (c *camera) send(ctx context.Context, channel, kind string, data map[string]any, history bool, id string) error {
	if ctx.Err() != nil {
		return ctx.Err()
	}
	token := c.client.Publish(c.up(channel, kind, history), 1, false, c.packet(kind, data, history, id))
	timeout := time.NewTimer(c.timeout)
	defer timeout.Stop()
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-token.Done():
		if token.Error() != nil {
			return fmt.Errorf("%s 发布失败", kind)
		}
		return nil
	case <-timeout.C:
		return fmt.Errorf("%s 等待 PUBACK 超时", kind)
	}
}
func (c *camera) onCommand(_ mqtt.Client, msg mqtt.Message) {
	if c.native() {
		if !msg.Retained() && len(msg.Payload()) <= 65536 {
			c.nativeCommand(msg)
		}
		return
	}
	var d command
	if msg.Retained() || len(msg.Payload()) > 65536 || json.Unmarshal(msg.Payload(), &d) != nil ||
		d.Action != "OPEN_GATE" || d.DeviceSn != c.a.serial || len(d.CommandID) != 32 || d.ExpireSeconds <= 0 || d.ExpireSeconds > 60 ||
		time.Now().After(d.IssuedAt.Add(time.Duration(d.ExpireSeconds)*time.Second)) {
		return
	}
	entry, ok := c.pending.Load(d.EventID)
	if !ok {
		return
	}
	w := entry.(*gateWaiter)
	if d.Data.PlateNo != w.plate {
		return
	}
	select {
	case w.reply <- gateReply{d.CommandID, time.Now()}:
	default:
	}
}

// Six base-plate positions (one city letter and five digits). Vary the
// starting point per run to avoid immediately repeating the previous batch.
func plate(seed string, i int) string {
	var start uint32
	for _, b := range []byte(seed) {
		start = start*31 + uint32(b)
	}
	j := (int(start) + i) % 2400000
	return fmt.Sprintf("湘%c%05d", "ABCDEFGHJKLMNPQRSTUVWXYZ"[j/100000], j%100000)
}
func (c *camera) request(index int) error {
	t := c.t
	s := &t.s
	id := c.id()
	if c.native() {
		id = t.nativeID()
	}
	channel, kind := "recognition", "PLATE_RECOGNITION"
	no := plate(s.ID, index)
	data := map[string]any{"plateNo": no, "plateColor": "BLUE", "confidence": 99, "vehicleType": "SMALL"}
	if s.Mode == "heartbeat" {
		channel, kind, data = "heartbeat", "HEARTBEAT", nil
	}
	var w *gateWaiter
	if s.Mode == "gate" {
		w = &gateWaiter{time.Now().UnixMilli(), no, make(chan gateReply, 1)}
		key := id
		if c.native() {
			key = "native"
		}
		c.pending.Store(key, w)
		defer c.pending.Delete(key)
	}
	started := time.Now()
	if err := c.send(t.ctx, channel, kind, data, s.Mode == "history", id); err != nil {
		return err
	}
	latency := time.Since(started)
	t.mu.Lock()
	s.Ack++
	if kind == "PLATE_RECOGNITION" {
		s.Images += t.pics.count
		s.ImageBytes += int64(t.pics.bytes)
	}
	t.ack.add(latency)
	t.mu.Unlock()
	if w == nil {
		return nil
	}
	timer := time.NewTimer(c.timeout)
	defer timer.Stop()
	var r gateReply
	select {
	case <-t.ctx.Done():
		return t.ctx.Err()
	case <-timer.C:
		t.mu.Lock()
		s.GateTimeouts++
		t.mu.Unlock()
		return errors.New("未等到匹配的开闸指令，请检查通行规则或设备绑定")
	case r = <-w.reply:
		t.mu.Lock()
		s.Gates++
		t.gate.add(r.received.Sub(started))
		t.mu.Unlock()
	}
	if c.native() {
		if err := c.send(t.ctx, "reply", "COMMAND_REPLY", nil, false, r.id); err != nil {
			return err
		}
		t.mu.Lock()
		s.NativeReplies++
		t.mu.Unlock()
		return nil
	}
	for _, status := range []string{"ACKNOWLEDGED", "EXECUTED"} {
		if err := c.send(t.ctx, "reply", "COMMAND_REPLY", map[string]any{"commandId": r.id, "status": status}, false, ""); err != nil {
			return err
		}
	}
	if err := c.send(t.ctx, "gate", "GATE_STATUS", map[string]any{"commandId": r.id, "state": "OPEN"}, false, ""); err != nil {
		return err
	}
	if err := c.send(t.ctx, "passage", "PASSAGE_CONFIRMED", map[string]any{"commandId": r.id, "plateNo": no}, false, ""); err != nil {
		return err
	}
	t.mu.Lock()
	s.Passages++
	t.mu.Unlock()
	return nil
}
