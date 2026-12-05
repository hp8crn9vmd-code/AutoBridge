# 0100. An assistant on the Gemini Live API inside AutoBridge

Status: accepted (removed in 5.0.0, see ADR 0101)

## Context

The Gemini app does not start in the car (ADR 0095, 0099). The user asked for the Gemini Live API as a voice controller
of AutoBridge: open, close and switch apps, commands and search inside apps. The API key is the user's own (Google AI
Studio).

## Decision

- `assistant/LiveAssistant`: a `BidiGenerateContent` WebSocket session (OkHttp), the key in the `x-goog-api-key`
  header. The model is the first one with `bidiGenerateContent` from the key's model list (`LiveProtocol.pickModel`,
  cached in prefs, reset on a model error). The answer is voice only (AUDIO) plus transcripts of both sides in a plate.
- The phone microphone at 16 kHz in 100 ms chunks; half duplex: while the answer plays and for 400 ms after, the
  microphone is not sent, otherwise the assistant hears itself from the car speakers. Voice is an `AudioTrack` at 24 kHz
  with `USAGE_ASSISTANT` (the desktop audio mix sees it). 20 s of silence — the session closes.
- Tool stage 1: `open_app`, `close_app`, `go_home`, `go_back`, `list_apps`, `media`. Search and actions inside apps
  (intents, then the accessibility tree and a screenshot) are the next stages.
- The key is stored only in the phone's prefs (`LiveKey`, app backup off) and is never logged. The assistant button next
  to the dock appears only with a key; the steering-wheel voice button without Alice calls the assistant, without a key
  — voice input.

## Consequences

- Needs internet, billed to the user's key; voice goes to Google while the session is open.
- The assistant cannot be interrupted by voice (half duplex) — only by tapping the plate.
- Not tested in a car: the `AQ.` key format in the WebSocket, the model name and the latency — look at the `LIVE` log.
