package hostmon

import (
	"syscall"
	"unsafe"
)

var kernel = syscall.NewLazyDLL("kernel32.dll")
var getTimes = kernel.NewProc("GetSystemTimes")
var getMemory = kernel.NewProc("GlobalMemoryStatusEx")

func Read() (Counters, error) {
	var idle, kernel, user uint64
	if ok, _, err := getTimes.Call(uintptr(unsafe.Pointer(&idle)), uintptr(unsafe.Pointer(&kernel)), uintptr(unsafe.Pointer(&user))); ok == 0 {
		return Counters{}, err
	}
	var mem struct {
		Length, Load     uint32
		Total, Available uint64
		Other            [5]uint64
	}
	mem.Length = uint32(unsafe.Sizeof(mem))
	if ok, _, err := getMemory.Call(uintptr(unsafe.Pointer(&mem))); ok == 0 {
		return Counters{}, err
	}
	return Counters{kernel + user, idle, mem.Total, mem.Available}, nil
}
