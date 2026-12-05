# 0121. USB session drop with the cable in: reopening the accessory

Status: accepted

## Context

Plan phase 10 (recovery). Wireless, the box and the dongle reconnect by themselves after a drop (`startWifiB`,
`box.scheduleRearm`), the desktop is held in grace (`BridgeHost.onUsbSessionClosed`) and recovered after a source failure
(`DesktopRecovery`, ADR 0109). USB had a gap: the session closed with a read/write error while the cable stayed in (the
accessory in `accessoryList`, permission granted). A new `USB_ACCESSORY_ATTACHED` comes only if the head unit itself
reconnects USB; otherwise the bridge waited until the end of grace and went down.

## Decision

`UsbReopenPolicy` (pure logic, tests): after a USB session closes, if it is not a Stop and the cable was not pulled, the
service reopens the accessory after 1.5 / 4 / 10 s (`command(null)` — the same path as a USB start). Before an attempt it
checks: no session, no Stop, no physical detach, the accessory with permission in the list. A session that lived 20 s
restores the budget; a physical detach and `finish()` reset it. An attempt that lands within grace goes into the same
desktop host (like a returning cable).

## Consequences

- A short USB failure (EIO, the head unit restarted its CarLife stack without reconnecting) — the desktop comes back
  without the driver's help; the log shows `USB: повторно открываю аксессуар`.
- If the head unit stays silent after reopening, the session waits as on a normal start; a head-unit reconnect gives a
  fresh `USB_ACCESSORY_ATTACHED`.
- Car check — an item in `docs/audit/12-qa.md`.
