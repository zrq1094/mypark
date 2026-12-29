package main

import (
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"net/netip"
	"regexp"
	"strings"
)

type Config struct {
	Monitor, MonitorHost                                                                 string
	MonitorPort                                                                          int
	Brand, Picture                                                                       string
	Target, Host, Mode                                                                   string
	Port, Cameras, Concurrent, Rounds, IntervalMS, ConnectRate, Heartbeat, Timeout, Step int
	TLS                                                                                  bool
}
type StartRequest struct {
	Pair string
	Config
	Credentials, FullImage, PlateImage string
	Confirm                            bool
}
type account struct{ serial, password string }

func randomID(n int) string {
	b := make([]byte, n)
	rand.Read(b)
	return hex.EncodeToString(b)
}

func generate(count int) []account {
	a := make([]account, count)
	for i := range a {
		a[i] = account{fmt.Sprintf("SIM-LOAD-%03d", i+1), randomID(20)}
	}
	return a
}

var serialPattern = regexp.MustCompile("^SIM-(LOAD-[0-9]{3,8}|CAM-00[12])$")

func (r StartRequest) prepare() ([]account, error) {
	if r.Cameras < 1 || r.Cameras > 10000 || r.Concurrent < 1 || r.Concurrent > 10000 ||
		r.Rounds < 1 || r.Rounds > 1000000 || r.IntervalMS < 0 || r.IntervalMS > 3600000 ||
		r.ConnectRate < 1 || r.ConnectRate > 1000 || r.Heartbeat < 0 || r.Heartbeat > 3600 ||
		r.Timeout < 1 || r.Timeout > 60 || r.Step < 0 || r.Step > r.Concurrent {
		return nil, fmt.Errorf("参数超出范围，请检查设备数、并发量和时间设置")
	}
	if versions[brandName(r.Brand)] == "" {
		return nil, fmt.Errorf("请选择设备协议")
	}
	switch r.Mode {
	case "heartbeat", "history", "live", "gate":
	default:
		return nil, fmt.Errorf("请选择压测场景")
	}
	if r.Mode == "gate" && r.Concurrent > r.Cameras {
		return nil, fmt.Errorf("通行场景每台相机同时只处理一辆车，请降低并发或增加相机")
	}
	if r.Target == "local" {
		return generate(r.Cameras), nil
	}
	ip, e := netip.ParseAddr(r.Host)
	if r.Target != "external" || !r.Confirm || e != nil || !ip.Is4() || !(ip.IsLoopback() || ip.IsPrivate()) || r.Port < 1 || r.Port > 65535 {
		return nil, fmt.Errorf("请填写本机或私有网络的测试 Broker IPv4 地址和端口，并确认环境隔离")
	}
	a := []account{}
	seen := map[string]bool{}
	for i, line := range strings.Split(strings.TrimPrefix(r.Credentials, "\ufeff"), "\n") {
		f := strings.Fields(line)
		if len(f) == 0 {
			continue
		}
		if len(f) != 2 || !serialPattern.MatchString(f[0]) || (brandName(r.Brand) != "SIMULATOR" && !strings.HasPrefix(f[0], "SIM-LOAD-")) || seen[f[0]] || len(f[1]) > 256 {
			return nil, fmt.Errorf("第 %d 行账号格式错误或序列号重复", i+1)
		}
		seen[f[0]] = true
		a = append(a, account{f[0], f[1]})
	}
	if len(a) < r.Cameras {
		return nil, fmt.Errorf("需要 %d 个独立账号，已读取 %d 个", r.Cameras, len(a))
	}
	return a[:r.Cameras], nil
}
func (c Config) width(round int) int {
	if c.Step == 0 {
		return c.Concurrent
	}
	return min(c.Concurrent, c.Step*round)
}
func (c Config) total() int {
	if c.Step == 0 {
		return c.Rounds * c.Concurrent
	}
	k := min(c.Rounds, c.Concurrent/c.Step)
	return k*(k+1)/2*c.Step + (c.Rounds-k)*c.Concurrent
}
