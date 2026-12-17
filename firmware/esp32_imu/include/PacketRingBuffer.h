#pragma once

#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include "BleContract.h"

// Fixed-capacity circular buffer for BleImuPacket.
// Overwrites the oldest packet when full so up to Capacity samples (5.12s @ 100 Hz)
// are retained across brief BLE disconnects without dynamic allocation or flash wear.
template <size_t Capacity>
class PacketRingBuffer {
public:
    PacketRingBuffer() : head_(0), tail_(0), count_(0), overwritten_(0) {}

    void push(const BleImuPacket& pkt) {
        buffer_[head_] = pkt;
        head_ = (head_ + 1) % Capacity;
        if (count_ == Capacity) {
            // Buffer full: advance tail to evict oldest packet
            tail_ = (tail_ + 1) % Capacity;
            overwritten_++;
        } else {
            count_++;
        }
    }

    bool pop(BleImuPacket& out) {
        if (count_ == 0) {
            return false;
        }
        out = buffer_[tail_];
        tail_ = (tail_ + 1) % Capacity;
        count_--;
        return true;
    }

    size_t size() const { return count_; }
    size_t capacity() const { return Capacity; }
    bool isEmpty() const { return count_ == 0; }
    bool isFull() const { return count_ == Capacity; }
    uint32_t overwrittenCount() const { return overwritten_; }

    void clear() {
        head_ = 0;
        tail_ = 0;
        count_ = 0;
        overwritten_ = 0;
    }

private:
    BleImuPacket buffer_[Capacity];
    size_t head_;
    size_t tail_;
    size_t count_;
    uint32_t overwritten_;
};
