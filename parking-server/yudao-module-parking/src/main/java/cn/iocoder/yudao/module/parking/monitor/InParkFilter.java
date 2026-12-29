package cn.iocoder.yudao.module.parking.monitor;

import jakarta.validation.constraints.Size;

public record InParkFilter(@Size(max = 24) String plate, Long entryFromMs, Long entryToMs) {
    PassageFilter visits() {
        return new PassageFilter(plate, "IN_PARK", entryFromMs, entryToMs, null, null);
    }
}
