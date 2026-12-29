package main

import (
	"flag"
	"fmt"
	"log"
	"mrparking/loadtest/hostmon"
	"net"
	"net/netip"
)

func main() {
	host := flag.String("host", "127.0.0.1", "本机绑定的内网 IPv4")
	port := flag.Int("port", 18762, "监控端口")
	flag.Parse()
	ip, e := netip.ParseAddr(*host)
	if e != nil || !ip.Is4() || !(ip.IsLoopback() || ip.IsPrivate()) || *port < 1 || *port > 65535 {
		log.Fatal("仅允许绑定本机或私有 IPv4 地址")
	}
	if _, e = hostmon.Read(); e != nil {
		log.Fatal(e)
	}
	s, pair, e := hostmon.Collector()
	if e != nil {
		log.Fatal(e)
	}
	l, e := net.Listen("tcp4", fmt.Sprintf("%s:%d", *host, *port))
	if e != nil {
		log.Fatal(e)
	}
	fmt.Println("MR Parking 只读主机采集器", l.Addr())
	fmt.Println("本次配对码（重启后更换，请勿分享）")
	fmt.Println(pair)
	fmt.Println("只采集 CPU 和内存。按 Ctrl+C 退出。")
	if ip.IsLoopback() {
		fmt.Println("当前仅限本机。如需远程采集，请使用 -host 指定服务器内网 IPv4。")
	}
	log.Fatal(s.ServeTLS(l, "", ""))
}
