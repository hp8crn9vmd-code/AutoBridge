# 0059. Hyundai CN7: SPS/PPS on FRAME_RATE_CHANGE, the desktop placeholder with the encoder's SPS

- Status: accepted
- Date: 2026-11-23
- Sources: h1254 (Elantra CN7, product `wp_cn7cpe_cn`), `AaBridgeCore.onCarlifeFrameRateChange`, `VideoSource.matchDesktopSps`

## Context

When the reversing camera turns off, the CN7 resets its decoder. The head unit sends no START after that, only
FRAME_RATE_CHANGE. The decoder does not take bare IDRs; the screen is green for up to 22 s. Another problem at desktop
start: the placeholder was encoded in Baseline (the h1207 ladder) and the desktop in the minimal format (High). The CN7
cannot digest a profile change without START; the screen is green for 7–17 s.

## Decision

On FRAME_RATE_CHANGE on the CN7 the bridge resets `outGotIdr` once and asks the encoder for an IDR. That IDR goes with
SPS/PPS, P-frames before it are dropped. After 2 s the request repeats in case the queue ate the first IDR. In desktop
mode the placeholder is encoded in the same minimal format as the desktop, so the SPS profile does not change.

## Alternatives

- SPS/PPS on every encoder IDR (h1254test1): a permanent black screen on the CN7.

## Consequences

h1254test2 and h1254test3 (on 4.3.0) work for the user; the problem is gone (confirmed 23.11). The placeholder without
the Baseline ladder is desktop mode only; in passthrough the h1207 ladder stays.
