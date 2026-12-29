package main

import (
	"context"
	"embed"
	"encoding/json"
	"flag"
	"fmt"
	"io/fs"
	"net"
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"runtime"
	"strconv"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

//go:embed web/*
var assets embed.FS

type app struct {
	mu                   sync.Mutex
	current              *task
	history              []Stats
	file                 string
	quit                 chan struct{}
	closing, registering bool
	jobs                 sync.WaitGroup
}

func (a *app) load() {
	if b, e := os.ReadFile(a.file); e == nil {
		var rows []Stats
		if json.Unmarshal(b, &rows) == nil {
			a.history = rows[:min(30, len(rows))]
		}
	}
}
func (a *app) run(t *task, accounts []account) {
	defer a.jobs.Done()
	t.run(accounts)
	a.mu.Lock()
	defer a.mu.Unlock()
	a.history = append([]Stats{t.snapshot()}, a.history...)
	if len(a.history) > 30 {
		a.history = a.history[:30]
	}
	if a.file == "" {
		return
	}
	b, err := json.Marshal(a.history)
	if err == nil {
		err = os.MkdirAll(filepath.Dir(a.file), 0700)
	}
	if err == nil {
		err = os.WriteFile(a.file+".tmp", b, 0600)
	}
	if err == nil {
		err = os.Rename(a.file+".tmp", a.file)
	}
	if err != nil {
		t.mu.Lock()
		t.logLocked("本机历史记录写入失败，请及时导出报告")
		t.mu.Unlock()
	}
}
func (a *app) status() Stats {
	a.mu.Lock()
	job := a.current
	a.mu.Unlock()
	if job == nil {
		return Stats{State: "待启动"}
	}
	return job.snapshot()
}
func (a *app) stream(w http.ResponseWriter, r *http.Request) {
	up := websocket.Upgrader{HandshakeTimeout: 3 * time.Second}
	conn, err := up.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	defer conn.Close()
	ticker := time.NewTicker(500 * time.Millisecond)
	defer ticker.Stop()
	for {
		conn.SetWriteDeadline(time.Now().Add(3 * time.Second))
		if conn.WriteJSON(a.status()) != nil {
			return
		}
		select {
		case <-ticker.C:
		case <-a.quit:
			return
		}
	}
}

func (a *app) handler(host string) http.Handler {
	mux := http.NewServeMux()
	files, _ := fs.Sub(assets, "web")
	mux.Handle("GET /", http.FileServer(http.FS(files)))
	mux.HandleFunc("GET /ws", a.stream)
	mux.HandleFunc("POST /api/register", a.register)
	mux.HandleFunc("POST /api/monitor", checkMonitor)
	mux.HandleFunc("GET /api/history", func(w http.ResponseWriter, r *http.Request) {
		a.mu.Lock()
		defer a.mu.Unlock()
		w.Header().Set("Content-Type", "application/json")
		json.NewEncoder(w).Encode(a.history)
	})
	mux.HandleFunc("POST /api/accounts", func(w http.ResponseWriter, r *http.Request) {
		n, _ := strconv.Atoi(r.URL.Query().Get("count"))
		if n < 1 || n > 10000 {
			http.Error(w, "相机数量应为 1–10000 台", 400)
			return
		}
		w.Header().Set("Content-Disposition", "attachment; filename=bulk.txt")
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		prefix := map[string]int{"HX": 1, "VZ": 2, "QY": 3}[r.URL.Query().Get("brand")]
		for i, v := range generate(n) {
			if prefix != 0 {
				v.serial = fmt.Sprintf("SIM-LOAD-%d%05d", prefix, i+1)
			}
			fmt.Fprintln(w, v.serial, v.password)
		}
	})
	mux.HandleFunc("POST /api/start", func(w http.ResponseWriter, r *http.Request) {
		var req StartRequest
		dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 11<<20))
		dec.DisallowUnknownFields()
		if dec.Decode(&req) != nil {
			http.Error(w, "请使用整数填写参数，检查文件大小", 400)
			return
		}
		accounts, err := req.prepare()
		if err != nil {
			http.Error(w, err.Error(), 400)
			return
		}
		a.mu.Lock()
		defer a.mu.Unlock()
		if a.closing || a.registering || a.current != nil && a.current.snapshot().Active {
			http.Error(w, "任务仍在运行", 409)
			return
		}
		if req.Target == "local" {
			req.Host = ""
			req.Port = 0
			req.TLS = false
		}
		pics, err := req.pictures()
		if err != nil {
			http.Error(w, err.Error(), 400)
			return
		}
		if req.Monitor != "remote" {
			req.MonitorHost = ""
			req.MonitorPort = 0
		}
		reader, prev, err := req.monitor(r.Context())
		if err != nil {
			http.Error(w, err.Error(), 400)
			return
		}
		job := newTask(req.Config)
		job.reader = reader
		job.prev = prev
		job.pics = pics
		job.s.ImageSize = pics.bytes
		a.current = job
		a.jobs.Add(1)
		go a.run(job, accounts)
		w.Header().Set("Content-Type", "application/json")
		json.NewEncoder(w).Encode(job.snapshot())
	})
	mux.HandleFunc("POST /api/{action}", func(w http.ResponseWriter, r *http.Request) {
		a.mu.Lock()
		defer a.mu.Unlock()
		if a.current != nil && a.current.snapshot().Active {
			if r.URL.Query().Get("id") != a.current.s.ID || !a.current.control(r.PathValue("action")) {
				http.Error(w, "任务状态已变化，请重试", 409)
				return
			}
		} else if r.PathValue("action") == "quit" && !a.closing && !a.registering {
			a.closing = true
			close(a.quit)
		} else {
			http.Error(w, "没有运行中的任务", 409)
		}
	})
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("X-MR-Server", "loadtest")
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		origin := r.Header.Get("Origin")
		if r.Host != host || origin != "" && origin != "http://"+host ||
			r.Method == "POST" && (r.Header.Get("X-MR-Load") != "1" || origin != "http://"+host) {
			http.Error(w, "仅允许本机控制台访问", 403)
			return
		}
		mux.ServeHTTP(w, r)
	})
}
func openBrowser(url string) {
	if runtime.GOOS == "windows" {
		exec.Command("rundll32", "url.dll,FileProtocolHandler", url).Start()
	} else {
		exec.Command("xdg-open", url).Start()
	}
}
func main() {
	port := flag.Int("port", 18761, "本机控制台端口")
	silent := flag.Bool("no-browser", false, "不自动打开浏览器")
	folder, _ := os.UserConfigDir()
	home := flag.String("data", filepath.Join(folder, "MRParking-LoadTest"), "报告保存目录")
	flag.Parse()
	host := fmt.Sprintf("127.0.0.1:%d", *port)
	url := "http://" + host
	listener, err := net.Listen("tcp", host)
	if err != nil {
		fmt.Println("本机端口被占用", url)
		if !*silent {
			client := &http.Client{Timeout: 2 * time.Second}
			if r, e := client.Get(url + "/api/history"); e == nil {
				defer r.Body.Close()
				if r.Header.Get("X-MR-Server") == "loadtest" {
					openBrowser(url)
				}
			}
		}
		return
	}
	a := &app{quit: make(chan struct{}), file: filepath.Join(*home, "reports.json")}
	a.load()
	server := http.Server{Handler: a.handler(host), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 15 * time.Second, IdleTimeout: 60 * time.Second}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()
	end := make(chan struct{})
	go func() { defer close(end); server.Serve(listener) }()
	fmt.Println("MR Parking 摄像头压测台", url, "  请保留此窗口，退出请在网页点击「退出程序」。")
	if !*silent {
		openBrowser(url)
	}
	select {
	case <-ctx.Done():
	case <-a.quit:
	case <-end:
	}
	a.mu.Lock()
	a.closing = true
	j := a.current
	a.mu.Unlock()
	if j != nil {
		j.control("stop")
		<-j.done
	}
	a.jobs.Wait()
	server.Shutdown(context.Background())
}
