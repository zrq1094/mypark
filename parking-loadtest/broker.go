package main

import (
	"encoding/json"
	broker "github.com/mochi-mqtt/server/v2"
	"github.com/mochi-mqtt/server/v2/listeners"
	"github.com/mochi-mqtt/server/v2/packets"
	"io"
	"log/slog"
	"strings"
	"time"
)

// The self-test broker only listens on a random loopback port for this run.
type localAuth struct {
	broker.HookBase
	passwords map[string]string
}

func (*localAuth) ID() string { return "sim" }
func (*localAuth) Provides(b byte) bool {
	return b == broker.OnConnectAuthenticate || b == broker.OnACLCheck
}
func (a *localAuth) OnConnectAuthenticate(c *broker.Client, p packets.Packet) bool {
	pw, ok := a.passwords[c.ID]
	return ok && c.ID == string(p.Connect.Username) && pw == string(p.Connect.Password)
}
func (*localAuth) OnACLCheck(c *broker.Client, topic string, write bool) bool {
	base := "parking/" + c.ID + "/"
	if write {
		if strings.HasPrefix(topic, base+"up/") {
			return true
		}
		for _, b := range []string{"HX", "VZ", "QY"} {
			for _, k := range []string{"DEVICE_ONLINE", "HEARTBEAT", "COMMAND_REPLY", "PLATE_RECOGNITION"} {
				if topic == upTopic(b, c.ID, k, false) || topic == upTopic(b, c.ID, k, true) {
					return true
				}
			}
		}
		return false
	}
	return strings.HasPrefix(topic, base+"down/") || topic == downTopic("HX", c.ID) || topic == downTopic("VZ", c.ID) || topic == downTopic("QY", c.ID)
}

func localBroker(accounts []account, gate bool) (*broker.Server, string, error) {
	s := broker.New(&broker.Options{InlineClient: true, Logger: slog.New(slog.NewTextHandler(io.Discard, nil))})
	auth := &localAuth{passwords: map[string]string{}}
	for _, a := range accounts {
		auth.passwords[a.serial] = a.password
	}
	if err := s.AddHook(auth, nil); err != nil {
		return nil, "", err
	}
	l := listeners.NewTCP(listeners.Config{ID: "local", Address: "127.0.0.1:0"})
	if err := s.AddListener(l); err != nil {
		return nil, "", err
	}
	if err := s.Serve(); err != nil {
		s.Close()
		return nil, "", err
	}
	if gate {
		if err := localNativeGates(s); err != nil {
			s.Close()
			return nil, "", err
		}
		err := s.Subscribe("parking/+/up/recognition", 1, func(_ *broker.Client, _ packets.Subscription, p packets.Packet) {
			var e struct {
				EventID    string
				DeviceSn   string
				Historical bool
				Data       struct{ PlateNo string }
			}
			if json.Unmarshal(p.Payload, &e) != nil || e.Historical || e.Data.PlateNo == "" {
				return
			}
			out, _ := json.Marshal(map[string]any{"deviceSn": e.DeviceSn, "action": "OPEN_GATE", "commandId": randomID(16),
				"issuedAt": time.Now().UTC(), "expireSeconds": 5, "eventId": e.EventID, "data": map[string]string{"plateNo": e.Data.PlateNo}})
			s.Publish("parking/"+e.DeviceSn+"/down/open", out, false, 1)
		})
		if err != nil {
			s.Close()
			return nil, "", err
		}
	}
	return s, "tcp://" + l.Address(), nil
}
