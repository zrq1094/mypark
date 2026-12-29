package main

import (
	"context"
	"encoding/json"
	"errors"
	"mrparking/loadtest/hostmon"
	"net/http"
	"time"
)

type resources struct {
	Valid           bool
	CPU, Memory     float64
	TotalMB, UsedMB uint64
}

func usage(prev, now hostmon.Counters) resources {
	if now.Total <= prev.Total || now.Idle < prev.Idle || now.Memory == 0 || now.Available > now.Memory {
		return resources{}
	}
	all, idle := now.Total-prev.Total, now.Idle-prev.Idle
	if idle > all {
		return resources{}
	}
	return resources{true, 100 * float64(all-idle) / float64(all), 100 * float64(now.Memory-now.Available) / float64(now.Memory), now.Memory >> 20, (now.Memory - now.Available) >> 20}
}
func (r StartRequest) monitor(ctx context.Context) (*hostmon.Reader, hostmon.Counters, error) {
	var reader *hostmon.Reader
	var err error
	switch r.Monitor {
	case "off", "":
		return nil, hostmon.Counters{}, nil
	case "local":
	case "remote":
		reader, err = hostmon.Remote(r.MonitorHost, r.MonitorPort, r.Pair)
	default:
		err = errors.New("未知的监控来源")
	}
	if err != nil {
		return nil, hostmon.Counters{}, err
	}
	sample, err := reader.Read(ctx)
	if err != nil {
		reader.Close()
	}
	return reader, sample, err
}

func checkMonitor(w http.ResponseWriter, r *http.Request) {
	var req StartRequest
	if json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&req) != nil || req.Monitor != "remote" && req.Monitor != "local" {
		http.Error(w, "请指定监控来源", 400)
		return
	}
	reader, first, e := req.monitor(r.Context())
	if e != nil {
		http.Error(w, e.Error(), 400)
		return
	}
	defer reader.Close()
	if !wait(r.Context(), 350*time.Millisecond) {
		return
	}
	last, e := reader.Read(r.Context())
	u := usage(first, last)
	if e != nil || !u.Valid {
		http.Error(w, "未能获取有效采样", 400)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(u)
}

func (t *task) collect(ctx context.Context) {
	cur, e := t.reader.Read(ctx)
	if e != nil && ctx.Err() != nil {
		return
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	s := &t.s
	u := usage(t.prev, cur)
	if e == nil {
		t.prev = cur
	}
	if e != nil || !u.Valid {
		if e != nil {
			if s.Host.Valid || s.Missed == 0 {
				t.logLocked("主机监控中断，继续压测并重试采集")
			}
			s.Missed++
			s.Host = resources{}
		}
		return
	}
	if !s.Host.Valid && s.Missed > 0 {
		t.logLocked("主机监控已恢复")
	}
	s.Host = u
	s.PeakCPU = max(s.PeakCPU, u.CPU)
	s.PeakMemory = max(s.PeakMemory, u.Memory)
	s.Readings++
	s.AvgCPU += (u.CPU - s.AvgCPU) / float64(s.Readings)
	s.AvgMemory += (u.Memory - s.AvgMemory) / float64(s.Readings)
}
