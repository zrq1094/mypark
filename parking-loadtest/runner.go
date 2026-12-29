package main

import (
	"context"
	"fmt"
	"mrparking/loadtest/hostmon"
	"sync"
	"sync/atomic"
	"time"
)

type Sample struct {
	Host                              resources
	Images                            int
	ImageBytes                        int64
	Second, Sent, Ack, Failed, Online int
}
type Stats struct {
	Host                                   resources
	Readings, Missed                       int
	PeakCPU, PeakMemory, AvgCPU, AvgMemory float64
	Images, ImageSize, NativeReplies       int
	ImageBytes                             int64
	ElapsedMS                              int64
	Config
	ID, State, Started, Note                                  string
	Active, Paused                                            bool
	Total, Online, PeakOnline, Connected, Lost, Round         int
	Sent, Ack, Failed, Canceled, Done, InFlight, Peak         int
	Beats, BeatErrors, Gates, Passages, GateTimeouts, Seconds int
	Avg, P95, P99, MaxMS, GateAvg, GateP95, Spread            float64
	Samples                                                   []Sample
	Logs                                                      []string
}
type task struct {
	reader    *hostmon.Reader
	prev      hostmon.Counters
	pics      images
	ctx       context.Context
	cancel    context.CancelFunc
	mu        sync.Mutex
	s         Stats
	start     time.Time
	ack, gate distribution
	resume    chan struct{}
	seq       atomic.Uint64
	done      chan struct{}
}

// Logarithmic histogram with 100 buckets per power of two, bounded for long runs.
type distribution struct {
	n         int
	sum, high time.Duration
	bins      [3301]int
}

func (d *distribution) add(v time.Duration) {
	d.n++
	d.sum += v
	d.high = max(d.high, v)
	us := max(0, v.Microseconds())
	size := int64(1)
	i := 0
	for us >= size*2 && i < 3200 {
		size *= 2
		i += 100
	}
	if us == 0 {
		d.bins[0]++
		return
	}
	d.bins[min(3300, 1+i+int((us-size)*100/size))]++
}
func (d *distribution) percentile(p int) float64 {
	if d.n == 0 {
		return 0
	}
	need := (d.n*p + 99) / 100
	for i, n := range d.bins {
		need -= n
		if need <= 0 {
			if i == 0 {
				return 0
			}
			size := int64(1) << ((i - 1) / 100)
			return float64(size+size*int64((i-1)%100)/100) / 1000
		}
	}
	return 0
}
func ms(v time.Duration) float64 { return float64(v) / 1e6 }
func (t *task) sampleLocked() {
	s := &t.s
	s.ElapsedMS = time.Since(t.start).Milliseconds()
	s.Seconds = int(s.ElapsedMS / 1000)
	if !s.Active {
		s.Seconds++
	}
	p := Sample{s.Host, s.Images, s.ImageBytes, s.Seconds, s.Sent, s.Ack, s.Failed, s.Online}
	if n := len(s.Samples); n > 0 && s.Samples[n-1].Second == p.Second {
		s.Samples[n-1] = p
	} else {
		if n >= 121 {
			s.Samples = s.Samples[1:]
		}
		s.Samples = append(s.Samples, p)
	}
}
func (t *task) snapshot() Stats {
	t.mu.Lock()
	defer t.mu.Unlock()
	s := t.s
	s.Avg = ms(t.ack.sum) / float64(max(1, t.ack.n))
	s.P95 = t.ack.percentile(95)
	s.P99 = t.ack.percentile(99)
	s.MaxMS = ms(t.ack.high)
	s.GateAvg = ms(t.gate.sum) / float64(max(1, t.gate.n))
	s.GateP95 = t.gate.percentile(95)
	s.Samples = append([]Sample{}, s.Samples...)
	s.Logs = append([]string{}, s.Logs...)
	return s
}
func (t *task) logLocked(format string, values ...any) {
	s := &t.s
	s.Logs = append(s.Logs, time.Now().Format("15:04:05")+"  "+fmt.Sprintf(format, values...))
	if len(s.Logs) > 60 {
		s.Logs = s.Logs[1:]
	}
}
func newTask(c Config) *task {
	ctx, cancel := context.WithCancel(context.Background())
	now := time.Now()
	return &task{ctx: ctx, cancel: cancel, start: now, done: make(chan struct{}),
		s: Stats{Config: c, ID: now.Format("20060102-150405") + "-" + randomID(4), Started: now.Format(time.RFC3339),
			State: "连接中", Active: true, Total: c.total()}}
}
func (t *task) control(action string) bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	if !t.s.Active || t.ctx.Err() != nil {
		return false
	}
	switch action {
	case "stop":
		t.s.State = "停止中"
		t.s.Paused = false
		t.cancel()
	case "pause":
		if t.s.State != "运行中" || t.s.Paused {
			return false
		}
		t.s.Paused = true
		t.resume = make(chan struct{})
		t.logLocked("已暂停新批次，保留心跳和在途请求")
	case "resume":
		if !t.s.Paused {
			return false
		}
		t.s.Paused = false
		close(t.resume)
		t.logLocked("继续发送")
	default:
		return false
	}
	return true
}
func wait(ctx context.Context, d time.Duration) bool {
	if d <= 0 {
		return ctx.Err() == nil
	}
	timer := time.NewTimer(d)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return false
	case <-timer.C:
		return true
	}
}

func (t *task) run(accounts []account) {
	defer close(t.done)
	s := &t.s
	c := s.Config
	tickDone := make(chan struct{})
	go func() {
		defer close(tickDone)
		ticker := time.NewTicker(time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-t.ctx.Done():
				return
			case <-ticker.C:
				if c.Monitor == "local" || c.Monitor == "remote" {
					t.collect(t.ctx)
				}
				t.mu.Lock()
				t.sampleLocked()
				t.mu.Unlock()
			}
		}
	}()
	result, note := t.execute(c, accounts)
	t.cancel()
	<-tickDone
	if c.Monitor == "local" || c.Monitor == "remote" {
		if time.Since(t.start) < 150*time.Millisecond {
			time.Sleep(150 * time.Millisecond)
		}
		ctx, cancel := context.WithTimeout(context.Background(), 1200*time.Millisecond)
		t.collect(ctx)
		cancel()
		t.reader.Close()
		t.reader = nil
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if s.State == "停止中" {
		result, note = "已停止", "用户停止了任务"
	}
	t.pics = images{}
	s.Active = false
	s.Paused = false
	s.State = result
	s.Note = note
	t.logLocked("%s · %s", result, note)
	t.sampleLocked()
}
func (t *task) execute(c Config, accounts []account) (string, string) {
	url := fmt.Sprintf("tcp://%s:%d", c.Host, c.Port)
	if c.TLS {
		url = fmt.Sprintf("ssl://%s:%d", c.Host, c.Port)
	}
	if c.Target == "local" {
		srv, addr, err := localBroker(accounts, c.Mode == "gate")
		if err != nil {
			return "失败", "无法启动内置 MQTT 服务"
		}
		defer srv.Close()
		url = addr
	}
	t.mu.Lock()
	t.logLocked("开始连接 %d 台相机 · MQTT 3.1.1 / QoS 1", c.Cameras)
	t.mu.Unlock()
	cams := make([]*camera, len(accounts))
	var group, bg sync.WaitGroup
	slots := make(chan struct{}, 128)
	ctx, cancel := context.WithCancel(t.ctx)
	// Pace dial starts and fail closed if the requested fleet cannot be assembled.
	first := time.Now()
	var failOnce sync.Once
	var fail string
connect:
	for i, a := range accounts {
		if !wait(ctx, time.Until(first.Add(time.Second*time.Duration(i)/time.Duration(c.ConnectRate)))) {
			break
		}
		select {
		case slots <- struct{}{}:
		case <-ctx.Done():
			break connect
		}
		group.Add(1)
		go func() {
			defer group.Done()
			defer func() { <-slots }()
			cam, err := t.dial(ctx, url, a)
			cams[i] = cam
			if err == nil && c.Heartbeat > 0 {
				bg.Add(1)
				go func() { defer bg.Done(); cam.heartbeat(ctx, i, len(cams)) }()
			}
			if err != nil {
				failOnce.Do(func() { fail = a.serial + " " + err.Error(); cancel() })
			}
		}()
	}
	group.Wait()

	defer func() {
		cancel()
		bg.Wait()
		t.mu.Lock()
		if t.s.State != "停止中" {
			t.s.State = "断开中"
		}
		t.mu.Unlock()
		for _, cam := range cams {
			if cam == nil {
				continue
			}
			slots <- struct{}{}
			group.Add(1)
			go func() { defer group.Done(); defer func() { <-slots }(); cam.close() }()
		}
		group.Wait()
	}()
	if fail != "" {
		return "失败", fail
	}
	if t.ctx.Err() != nil {
		return "已停止", "连接已取消"
	}
	t.mu.Lock()
	if t.s.Online != c.Cameras {
		t.mu.Unlock()
		return "失败", "设备在准备阶段掉线"
	}
	t.s.State = "运行中"
	t.logLocked("已就绪 %d 台 · 计划 %d 次请求", c.Cameras, t.s.Total)
	t.mu.Unlock()
	offset := 0
	for r := 1; r <= c.Rounds; r++ {
		for {
			t.mu.Lock()
			if !t.s.Paused {
				t.s.Round = r
				t.mu.Unlock()
				break
			}
			ch := t.resume
			t.mu.Unlock()
			select {
			case <-ch:
			case <-t.ctx.Done():
				return "已停止", "调度已停止"
			}
		}
		if t.ctx.Err() != nil {
			return "已停止", "调度已停止"
		}
		n := c.width(r)
		started := time.Now()
		t.batch(cams, offset, n)
		offset += n
		t.mu.Lock()
		if r <= 3 || r == c.Rounds || r%max(10, c.Rounds/20) == 0 {
			t.logLocked("第 %d 轮 · %d 并发 · 累计确认 %d 条", r, n, t.s.Ack)
		}
		lost := t.s.Lost
		t.mu.Unlock()
		if lost > 0 {
			return "失败", "设备意外断开，已停止发起新批次"
		}
		if r < c.Rounds && !wait(ctx, time.Until(started.Add(time.Duration(c.IntervalMS)*time.Millisecond))) {
			break
		}
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.s.Failed+t.s.BeatErrors > 0 {
		return "有异常", "存在失败请求或心跳，请检查日志"
	}
	return "已完成", "所有批次已结束"
}

// All workers rendezvous before release. Peak counts started but unfinished
// requests, not merely the configured width of the barrier.
func (t *task) batch(cams []*camera, offset, n int) {
	var ready, finished sync.WaitGroup
	ready.Add(n)
	finished.Add(n)
	release := make(chan struct{})
	var first, last time.Time
	for i := range n {
		go func() {
			defer finished.Done()
			cam := cams[(offset+i)%len(cams)]
			ready.Done()
			<-release
			if t.ctx.Err() != nil {
				return
			}
			t.mu.Lock()
			now := time.Now()
			if first.IsZero() {
				first = now
			}
			last = now
			s := &t.s
			s.Sent++
			s.InFlight++
			s.Peak = max(s.Peak, s.InFlight)
			t.mu.Unlock()
			err := cam.request(offset + i)
			t.mu.Lock()
			s.InFlight--
			if err == nil {
				s.Done++
			} else if t.ctx.Err() != nil {
				s.Canceled++
			} else {
				s.Failed++
				if s.Failed <= 10 || s.Failed%100 == 0 {
					t.logLocked("%s · %s", cam.a.serial, err)
				}
			}
			t.mu.Unlock()
		}()
	}
	ready.Wait()
	close(release)
	finished.Wait()
	t.mu.Lock()
	t.s.Spread = max(t.s.Spread, ms(last.Sub(first)))
	t.mu.Unlock()
}

func (cam *camera) heartbeat(ctx context.Context, i, count int) {
	t := cam.t
	period := time.Duration(t.s.Heartbeat) * time.Second
	if !wait(ctx, period*time.Duration(i+1)/time.Duration(count)) {
		return
	}
	for ctx.Err() == nil {
		err := cam.send(ctx, "heartbeat", "HEARTBEAT", nil, false, "")
		t.mu.Lock()
		if err == nil {
			t.s.Beats++
		} else if ctx.Err() == nil {
			t.s.BeatErrors++
		}
		t.mu.Unlock()
		if !wait(ctx, period) {
			return
		}
	}
}
