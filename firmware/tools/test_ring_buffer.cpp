#include <assert.h>
#include <stdio.h>
#include <stdint.h>

#include "../esp32_imu/include/BleContract.h"
#include "../esp32_imu/include/PacketRingBuffer.h"

static BleImuPacket make_pkt(uint32_t ts_ms, uint8_t seq) {
    BleImuPacket p{};
    p.timestamp_ms = ts_ms;
    p.quat_w = 16384;
    p.battery_pct = 95;
    p.status_flags = (uint8_t)((seq & MRFIT_FLAG_SEQ_MASK) << MRFIT_FLAG_SEQ_SHIFT);
    return p;
}

int main() {
    static_assert(sizeof(BleImuPacket) == 20, "BleImuPacket must be 20 bytes");

    PacketRingBuffer<512> rb;
    assert(rb.isEmpty());
    assert(rb.capacity() == 512);

    // Push 600 packets (10ms apart -> 6.00 seconds, 6-bit seq wraps 9+ times)
    for (uint32_t i = 0; i < 600; ++i) {
        rb.push(make_pkt(i * 10, (uint8_t)(i & 0x3F)));
    }

    assert(rb.isFull());
    assert(rb.size() == 512);
    assert(rb.overwrittenCount() == 88);

    // Pop all 512 packets: must start at index 88 (880 ms) and end at 599 (5990 ms)
    uint32_t prev_ts = 0;
    for (size_t k = 0; k < 512; ++k) {
        BleImuPacket out{};
        assert(rb.pop(out));
        uint32_t expected_idx = (uint32_t)(88 + k);
        uint32_t expected_ts = expected_idx * 10;
        uint8_t expected_seq = (uint8_t)(expected_idx & 0x3F);
        uint8_t got_seq = (uint8_t)((out.status_flags >> MRFIT_FLAG_SEQ_SHIFT) & MRFIT_FLAG_SEQ_MASK);

        assert(out.timestamp_ms == expected_ts);
        assert(got_seq == expected_seq);
        if (k > 0) {
            assert(out.timestamp_ms > prev_ts);
        }
        prev_ts = out.timestamp_ms;
    }

    assert(rb.isEmpty());
    BleImuPacket empty_out{};
    assert(!rb.pop(empty_out));

    printf("PASS: PacketRingBuffer<512> capacity=512, overwritten=88, monotonic timestamp_ms & 6-bit seq wraparound verified.\n");
    return 0;
}
