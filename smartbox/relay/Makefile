# Relay of the smartBox box (AK3918). Two targets:
#   make arm    - a static build for ARM EABI5 soft-float (production, for the box)
#   make native - a local host build for the smoke test (test_relay.py)
#
# qemu run of the ARM binary: qemu-arm ./relay-arm  (see README.md).

ARMCC   ?= arm-linux-gnueabi-gcc
CFLAGS  := -O2 -Wall -Wextra -pthread
LDFLAGS := -pthread

.PHONY: all arm native clean
all: arm native

arm: relay-arm
relay-arm: relay.c
	$(ARMCC) $(CFLAGS) -static -o $@ $< $(LDFLAGS)

native: relay
relay: relay.c
	$(CC) $(CFLAGS) -o $@ $< $(LDFLAGS)

clean:
	rm -f relay relay-arm
