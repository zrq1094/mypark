package main

import (
	"encoding/json"
	"fmt"
	"github.com/mochi-mqtt/server/v2"
	"github.com/mochi-mqtt/server/v2/packets"
	"net"
	"os"
	"strconv"
	"strings"
	"testing"
	"time"
)

func base() Config {
	return Config{Target: "local", Mode: "gate", Cameras: 12, Concurrent: 8, Rounds: 3, ConnectRate: 500, Timeout: 3}
}
func launch(t *testing.T, r StartRequest) *task {
	t.Helper()
	a, e := r.prepare()
	if e != nil {
		t.Fatal(e)
	}
	job := newTask(r.Config)
	go job.run(a)
	t.Cleanup(func() { job.cancel(); <-job.done })
	return job
}
func result(t *testing.T, job *task) Stats {
	t.Helper()
	select {
	case <-job.done:
	case <-time.After(25 * time.Second):
		t.Fatal("task timed out")
	}
	s := job.snapshot()
	t.Logf("%s %s: online peak %d, attempts %d, ack %d, peak %d, p95 %.3f ms, gates %d, passage %d, failed %d", s.Target, s.Mode, s.PeakOnline, s.Sent, s.Ack, s.Peak, s.P95, s.Gates, s.Passages, s.Failed)
	return s
}
func TestSelfTest(t *testing.T) {
	for _, mode := range []string{"gate", "heartbeat", "history", "live"} {
		c := base()
		c.Mode = mode
		if mode != "gate" {
			c.Concurrent = 30
		}
		s := result(t, launch(t, StartRequest{Config: c}))
		if s.State != "已完成" || s.PeakOnline != c.Cameras || s.Done != s.Total || s.InFlight != 0 || s.Ack != s.Total || s.Peak > c.Concurrent || s.Online != 0 || s.P95 > s.MaxMS || mode == "gate" && s.Passages != s.Total {
			t.Fatalf("%+v", s)
		}
	}
}
func TestRamp(t *testing.T) {
	c := base()
	c.Step = 3
	c.Rounds = 5
	s := result(t, launch(t, StartRequest{Config: c}))
	if s.Total != 33 || s.Done != 33 {
		t.Fatalf("%+v", s)
	}
}
func TestControl(t *testing.T) {
	c := base()
	c.IntervalMS = 200
	c.Rounds = 50
	c.Heartbeat = 1
	j := launch(t, StartRequest{Config: c})
	until := time.Now().Add(5 * time.Second)
	for j.snapshot().Done == 0 && time.Now().Before(until) {
		time.Sleep(10 * time.Millisecond)
	}
	if !j.control("pause") {
		t.Fatal("pause")
	}
	time.Sleep(300 * time.Millisecond)
	s := j.snapshot()
	time.Sleep(300 * time.Millisecond)
	if s.Sent != j.snapshot().Sent || s.Beats == 0 || !j.control("resume") {
		t.Fatal("pause / resume or heartbeat")
	}
	time.Sleep(300 * time.Millisecond)
	if !j.control("stop") {
		t.Fatal("stop")
	}
	end := result(t, j)
	if end.Sent <= s.Sent || end.State != "已停止" || end.Sent != end.Done+end.Failed+end.Canceled {
		t.Fatal(end)
	}
}
func TestAccounts(t *testing.T) {
	c := base()
	c.Target = "external"
	c.Host = "127.0.0.1"
	c.Port = 1883
	c.Cameras = 2
	c.Concurrent = 1
	r := StartRequest{Config: c, Credentials: "SIM-LOAD-001 abc\r\nSIM-LOAD-002 xyz", Confirm: true}
	if _, e := r.prepare(); e != nil {
		t.Fatal(e)
	}
	for _, bad := range []string{"", "SIM-LOAD-001 abc", "SIM-LOAD-001 abc\nSIM-LOAD-001 xyz", "REAL-001 abc\nSIM-LOAD-002 xyz"} {
		x := r
		x.Credentials = bad
		if _, e := x.prepare(); e == nil {
			t.Fatal("allowed invalid accounts")
		}
	}
	r.Host = "203.0.113.1"
	if _, e := r.prepare(); e == nil {
		t.Fatal("expected private IP only")
	}
}
func TestExternal(t *testing.T) {
	a := generate(3)
	broker, addr, e := localBroker(a, false)
	if e != nil {
		t.Fatal(e)
	}
	defer broker.Close()
	got := make(chan []byte, 20)
	broker.Subscribe("parking/+/up/recognition", 2, func(_ *mqtt.Client, _ packets.Subscription, p packets.Packet) { got <- p.Payload })
	_, port, _ := net.SplitHostPort(strings.TrimPrefix(addr, "tcp://"))
	c := base()
	c.Target = "external"
	c.Mode = "history"
	c.Host = "127.0.0.1"
	c.Port, _ = strconv.Atoi(port)
	c.Cameras = 3
	c.Concurrent = 2
	c.Rounds = 3
	r := StartRequest{Config: c, Confirm: true}
	for _, v := range a {
		r.Credentials += fmt.Sprintln(v.serial, v.password)
	}
	s := result(t, launch(t, r))
	if s.Done != 6 {
		t.Fatal(s)
	}
	seen := map[string]bool{}
	counts := map[string]int{}
	for range 6 {
		var ev struct {
			EventID, DeviceSn, Brand, EventType string
			Historical                          bool
		}
		select {
		case pkt := <-got:
			if json.Unmarshal(pkt, &ev) != nil || !ev.Historical || ev.Brand != "SIMULATOR" || ev.EventType != "PLATE_RECOGNITION" || seen[ev.EventID] {
				t.Fatal("invalid history")
			}
			seen[ev.EventID] = true
			counts[ev.DeviceSn]++
		case <-time.After(time.Second):
			t.Fatal("missing recognition")
		}
	}
	for _, v := range a {
		if counts[v.serial] != 2 {
			t.Fatal(counts)
		}
	}
	r.Mode = "gate"
	r.Timeout = 1
	r.Rounds = 1
	s = result(t, launch(t, r))
	if s.GateTimeouts != 2 || s.Failed != 2 || s.Ack != 2 || s.Passages != 0 {
		t.Fatal(s)
	}
	r.Credentials = strings.ReplaceAll(r.Credentials, a[0].password, "bad")
	s = result(t, launch(t, r))
	if s.State != "失败" || s.Sent != 0 {
		t.Fatal(s)
	}
}

func TestLargeLocal(t *testing.T) {
	if os.Getenv("MR_LARGE_TEST") != "1" {
		t.Skip("opt-in local loopback capacity test")
	}
	c := base()
	c.Cameras = 10000
	c.Concurrent = 1000
	c.Rounds = 10
	c.ConnectRate = 1000
	c.Heartbeat = 30
	c.Timeout = 8
	j := launch(t, StartRequest{Config: c})
	select {
	case <-j.done:
	case <-time.After(90 * time.Second):
		t.Fatal("local run timed out")
	}
	s := result(t, j)
	if s.PeakOnline != c.Cameras || s.Passages != 10000 || s.Failed != 0 || s.Lost != 0 {
		t.Fatal(s.Note, s.Logs)
	}
}
