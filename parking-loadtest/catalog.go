package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/netip"
	"strings"
	"time"
)

// Optional, explicit registration against the existing test project's catalog.
// No credentials are placed in task configuration, logs or the report archive.
type registration struct {
	Brand                       string
	Host, Token                 string
	Port, Tenant, Project, Area int
	HTTPS, Confirm              bool
	Serials                     []string
}
type catalogItem struct {
	ID, ProjectID, AreaID, LaneID                           int
	Enabled                                                 bool
	Name, Code, Direction, Brand, Position, ProtocolVersion string
}

func (r registration) call(ctx context.Context, path string, post any, out any) error {
	scheme := "http"
	if r.HTTPS {
		scheme = "https"
	}
	method := "GET"
	var body io.Reader
	if post != nil {
		method = "POST"
		b, err := json.Marshal(post)
		if err != nil {
			return err
		}
		body = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, fmt.Sprintf("%s://%s:%d/admin-api/parking/%s", scheme, r.Host, r.Port, path), body)
	if err != nil {
		return fmt.Errorf("无效的管理端地址")
	}
	req.Header.Set("tenant-id", fmt.Sprint(r.Tenant))
	req.Header.Set("Authorization", "Bearer "+strings.TrimPrefix(strings.TrimSpace(r.Token), "Bearer "))
	req.Header.Set("Content-Type", "application/json")
	client := http.Client{Timeout: 10 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	resp, err := client.Do(req)
	if err != nil {
		return fmt.Errorf("请求未完成，请核对地址及网络")
	}
	defer resp.Body.Close()
	var result struct {
		Code *int
		Data json.RawMessage
	}
	if resp.StatusCode != 200 || json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(&result) != nil || result.Code == nil {
		return fmt.Errorf("管理端响应异常，请检查端口和权限")
	}
	if *result.Code != 0 {
		return fmt.Errorf("%s 返回错误 %d，请核对权限、编号与登录状态", strings.Split(path, "?")[0], *result.Code)
	}
	if json.Unmarshal(result.Data, out) != nil {
		return fmt.Errorf("管理端返回数据格式错误")
	}
	return nil
}

func (r registration) list(ctx context.Context, kind string) (map[string]catalogItem, error) {
	items := map[string]catalogItem{}
	for page := 1; page <= 1000; page++ {
		var result struct {
			List  []catalogItem
			Total int
		}
		path := fmt.Sprintf("%s/page?projectId=%d&pageSize=200&pageNo=%d", kind, r.Project, page)
		if err := r.call(ctx, path, nil, &result); err != nil {
			return nil, err
		}
		for _, v := range result.List {
			if v.ProjectID != r.Project || v.ID < 1 || items[v.Code].ID != 0 {
				return nil, fmt.Errorf("项目资料不一致，请刷新后重试")
			}
			items[v.Code] = v
		}
		if len(items) == result.Total {
			return items, nil
		}
		if len(result.List) == 0 {
			break
		}
	}
	return nil, fmt.Errorf("无法完整获取项目列表")
}

func (r registration) register(ctx context.Context, progress func(int)) error {
	ip, e := netip.ParseAddr(r.Host)
	if !r.Confirm || e != nil || !ip.Is4() || !(ip.IsLoopback() || ip.IsPrivate()) || r.Port < 1 || r.Port > 65535 || r.Tenant < 1 || r.Area < 1 || r.Project < 1 || strings.TrimSpace(r.Token) == "" || len(r.Serials) == 0 || len(r.Serials) > 10000 {
		return fmt.Errorf("请填写隔离测试服地址、凭据及有效的项目和区域 ID")
	}
	brand := brandName(r.Brand)
	if versions[brand] == "" {
		return fmt.Errorf("未知协议")
	}
	seen := map[string]bool{}
	for _, sn := range r.Serials {
		if !serialPattern.MatchString(sn) || !strings.HasPrefix(sn, "SIM-LOAD-") || seen[sn] {
			return fmt.Errorf("批量建档仅支持独立的 SIM-LOAD 账号")
		}
		seen[sn] = true
	}
	var project, area catalogItem
	if err := r.call(ctx, fmt.Sprintf("project/get?id=%d", r.Project), nil, &project); err != nil {
		return err
	}
	if project.ID != r.Project || !project.Enabled || !strings.Contains(project.Name, "压测") {
		return fmt.Errorf("只允许在名称含「压测」的已启用专用停车场建档")
	}
	if err := r.call(ctx, fmt.Sprintf("area/get?id=%d", r.Area), nil, &area); err != nil {
		return err
	}
	if area.ID != r.Area || area.ProjectID != r.Project || !area.Enabled {
		return fmt.Errorf("请检查区域归属及启用状态")
	}
	lanes, err := r.list(ctx, "lane")
	if err != nil {
		return err
	}
	devices, err := r.list(ctx, "device")
	if err != nil {
		return err
	}
	for _, d := range devices {
		if d.Brand != "SIMULATOR" && !(versions[d.Brand] != "" && strings.HasPrefix(d.Code, "SIM-LOAD-") && serialPattern.MatchString(d.Code) && d.Name == "压测相机-"+d.Code) {
			return fmt.Errorf("该停车场存在非模拟设备，已拒绝建档")
		}
	}
	for _, sn := range r.Serials {
		code := "990" + strings.TrimPrefix(sn, "SIM-LOAD-")
		l := lanes[code]
		if l.ID != 0 && (l.Name != "压测入口-"+sn || l.AreaID != r.Area || l.Direction != "ENTRY" || !l.Enabled) {
			return fmt.Errorf("车道 %s 已占用，未修改已有资料", code)
		}
		if d := devices[sn]; d.ID != 0 && (d.LaneID != l.ID || d.Position != "PRIMARY" || !d.Enabled || d.Brand != brand || d.ProtocolVersion != versions[brand]) {
			return fmt.Errorf("%s 绑定不一致，未修改已有资料", sn)
		}
	}
	for i, sn := range r.Serials {
		code := "990" + strings.TrimPrefix(sn, "SIM-LOAD-")
		lane := lanes[code].ID
		if lane == 0 {
			data := map[string]any{"name": "压测入口-" + sn, "code": code, "enabled": true, "projectId": r.Project, "areaId": r.Area, "direction": "ENTRY"}
			if err := r.call(ctx, "lane/create", data, &lane); err != nil {
				return fmt.Errorf("车道 %s · %w", code, err)
			}
			if lane < 1 {
				return fmt.Errorf("未获得有效车道编号")
			}
		}
		if devices[sn].ID == 0 {
			data := map[string]any{"name": "压测相机-" + sn, "code": sn, "enabled": true, "projectId": r.Project, "laneId": lane, "brand": brand, "position": "PRIMARY", "protocolVersion": versions[brand], "clientId": sn}
			var id int
			if err := r.call(ctx, "device/create", data, &id); err != nil {
				return fmt.Errorf("%s · %w", sn, err)
			}
			if id < 1 {
				return fmt.Errorf("未获得有效设备编号")
			}
		}
		progress(i + 1)
	}
	return nil
}

func (a *app) register(w http.ResponseWriter, req *http.Request) {
	var r registration
	if json.NewDecoder(http.MaxBytesReader(w, req.Body, 1<<20)).Decode(&r) != nil {
		http.Error(w, "请检查建档参数", 400)
		return
	}
	a.mu.Lock()
	if a.closing || a.registering || a.current != nil && a.current.snapshot().Active {
		a.mu.Unlock()
		http.Error(w, "存在进行中的任务", 409)
		return
	}
	a.registering = true
	a.mu.Unlock()
	defer func() { a.mu.Lock(); a.registering = false; a.mu.Unlock() }()
	w.Header().Set("Content-Type", "application/x-ndjson")
	emit := func(n int, msg string) {
		json.NewEncoder(w).Encode(map[string]any{"count": n, "message": msg})
		http.NewResponseController(w).Flush()
	}
	emit(0, "")
	n := 0
	err := r.register(req.Context(), func(count int) {
		n = count
		if n%10 == 0 {
			emit(n, "")
		}
	})
	if err != nil {
		emit(n, err.Error())
		return
	}
	emit(n, "建档完成")
}
