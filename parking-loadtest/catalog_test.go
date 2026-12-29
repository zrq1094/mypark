package main

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"testing"
)

func TestRegistration(t *testing.T) {
	for _, brand := range []string{"SIMULATOR", "HX", "VZ", "QY"} {
		t.Run(brand, func(t *testing.T) { checkCatalog(t, brand) })
	}
}
func checkCatalog(t *testing.T, brand string) {
	var lock sync.Mutex
	items := map[string][]catalogItem{}
	project := "专用压测停车场"
	writes := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		lock.Lock()
		defer lock.Unlock()
		if r.Header.Get("tenant-id") != "2" || r.Header.Get("Authorization") != "Bearer demo" {
			http.Error(w, "auth", 403)
			return
		}
		key := strings.TrimPrefix(r.URL.Path, "/admin-api/parking/")
		kind := strings.Split(key, "/")[0]
		var result any
		switch key {
		case "project/get":
			result = map[string]any{"id": 3, "name": project, "enabled": true}
		case "area/get":
			result = map[string]any{"id": 4, "projectId": 3, "enabled": true}
		case "lane/page", "device/page":
			if r.URL.Query().Get("projectId") != "3" {
				t.Error("missing project")
			}
			result = map[string]any{"list": items[kind], "total": len(items[kind])}
		case "lane/create", "device/create":
			var v catalogItem
			if r.Method != "POST" || json.NewDecoder(r.Body).Decode(&v) != nil || !v.Enabled || v.ProjectID != 3 || v.Code == "" {
				t.Error("registration data")
			}
			if kind == "device" && (v.Position != "PRIMARY" || v.Brand != brand || v.ProtocolVersion != versions[brand] || v.LaneID == 0) {
				t.Error("device")
			}
			if kind == "lane" && (v.Direction != "ENTRY" || v.AreaID != 4) {
				t.Error("lane")
			}
			writes++
			v.ID = writes
			items[kind] = append(items[kind], v)
			result = v.ID
		default:
			t.Error(key)
		}
		json.NewEncoder(w).Encode(map[string]any{"code": 0, "data": result})
	}))
	defer srv.Close()
	port, _ := strconv.Atoi(strings.Split(srv.URL, ":")[2])
	r := registration{Brand: brand, Host: "127.0.0.1", Port: port, Tenant: 2, Token: "demo", Project: 3, Area: 4, Serials: []string{"SIM-LOAD-001", "SIM-LOAD-002"}, Confirm: true}
	count := 0
	register := func() error { return r.register(context.Background(), func(i int) { count = i }) }
	for range 2 {
		if err := register(); err != nil || count != 2 {
			t.Fatal(err, count)
		}
	}
	lock.Lock()
	if writes != 4 {
		t.Error("duplicate writes")
	}
	items["lane"][1].Name = "changed"
	lock.Unlock()
	if register() == nil {
		t.Error("accepted conflict")
	}
	lock.Lock()
	items["lane"][1].Name = "压测入口-SIM-LOAD-002"
	project = "非测试停车场"
	lock.Unlock()
	if register() == nil {
		t.Error("accepted unrelated project")
	}
	lock.Lock()
	defer lock.Unlock()
	if writes != 4 {
		t.Error("unexpected writes")
	}
}

func TestAPI(t *testing.T) {
	a := app{quit: make(chan struct{}), file: filepath.Join(t.TempDir(), "reports.json")}
	const host = "127.0.0.1:18764"
	h := a.handler(host)
	call := func(origin string, data string) int {
		req := httptest.NewRequest("POST", "http://"+host+"/api/start", strings.NewReader(data))
		req.Header.Set("Origin", origin)
		req.Header.Set("X-MR-Load", "1")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, req)
		return w.Code
	}
	r := StartRequest{Config: base(), Credentials: "NEVER_SAVE_THIS"}
	b, _ := json.Marshal(r)
	for _, origin := range []string{"", "http://example.com"} {
		if call(origin, string(b)) != 403 {
			t.Error("unexpected origin accepted")
		}
	}
	if status := call("http://"+host, string(b)); status != 200 {
		t.Fatal(fmt.Sprint(status))
	}
	a.jobs.Wait()
	data, err := os.ReadFile(a.file)
	if err != nil || strings.Contains(string(data), "NEVER_SAVE_THIS") {
		t.Fatal("history")
	}
	a.history = nil
	a.load()
	if len(a.history) != 1 || a.history[0].Passages != 24 {
		t.Fatal("invalid history")
	}
}
