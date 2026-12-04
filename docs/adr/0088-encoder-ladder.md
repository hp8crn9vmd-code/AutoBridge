# 0088. Encoder ladder with a real trial and memory per head unit

Date: 2026-12-04

## Context

Stage 3 of the plan. The phone's codec declarations are stricter than the hardware (1080x1728 portrait
refused at 60 fps but encoded fine: 4.7.1), and on other phones the reverse happens. Guessing from
declarations alone gave either "failed to create the CarLife encoder Surface" or a needlessly small picture.

## Decision

Before VIDEO_ENCODER_INIT_DONE (after it the size cannot change), `CarLifeSession.climbEncoderLadder` tries
real configurations with `MediaCodecEncoderProbe` (createByCodecName, configure with Surface input,
createInputSurface, start, stop, release), in this order (`EncoderLadder.plan`):

1. what already worked on this head unit for this request (`PrefsEncoderMemory`);
2. full size: on each encoder the needed fps, then 30, then 20; hardware encoders first, those that declare
   the size first, software last;
3. smaller sizes with the same aspect ratio (90 % ... 50 %), same order.

Steps that already failed on this head unit are skipped. The budget is 2.5 s, at most 24 steps. Nothing
configured means the old behaviour. The chosen encoder name goes to `AaTranscoder.preferredEncoder`.

The verdict comes from real use (`judgeLadder`): desktop frames going out mean remember the step; a desktop
error or 8 s without frames means mark it failed. The memory key is the head unit (name/channel) plus the
size it asked for.

## Consequences

The first connection to a new head unit can take up to 2.5 s longer before INIT_DONE. A probe passing does
not guarantee the full transcoder configuration (QP, levels) passes; that case is caught by the verdict and
skipped next time. The video report (ADR 0087) shows a smaller size as "size differs from what the car asked".
