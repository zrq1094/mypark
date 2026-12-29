package hostmon

import (
	"errors"
	"fmt"
	"os"
	"strings"
)

func Read() (Counters, error) {
	b, e := os.ReadFile("/proc/stat")
	if e != nil {
		return Counters{}, e
	}
	var user, nice, sys, idle, iowait, irq, soft, steal uint64
	if _, e = fmt.Sscanf(string(b), "cpu %d %d %d %d %d %d %d %d", &user, &nice, &sys, &idle, &iowait, &irq, &soft, &steal); e != nil {
		return Counters{}, e
	}
	b, e = os.ReadFile("/proc/meminfo")
	if e != nil {
		return Counters{}, e
	}
	var total, avail uint64
	found := false
	for _, line := range strings.Split(string(b), "\n") {
		if strings.HasPrefix(line, "MemTotal:") {
			fmt.Sscanf(line, "MemTotal: %d", &total)
		}
		if strings.HasPrefix(line, "MemAvailable:") {
			_, e = fmt.Sscanf(line, "MemAvailable: %d", &avail)
			found = e == nil
		}
	}
	if total == 0 || !found {
		return Counters{}, errors.New("missing memory stats")
	}
	return Counters{user + nice + sys + idle + iowait + irq + soft + steal, idle + iowait, total * 1024, avail * 1024}, nil
}
