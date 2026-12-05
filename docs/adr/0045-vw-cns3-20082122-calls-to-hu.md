# 0045. VW CNS3 20082122: calls are reported to the head unit by a flag, as on Delphi

- Status: accepted
- Date: 2026-11-17
- Sources: h1239, h602, `AaBridgeCore.huReportsCalls`

## Context

On a VW Tharu XR (CNS3, channel 20082122) with the phone on BT the other party could not hear the driver. The "Tell the
head unit about calls" box was ticked, but the message to the head unit and the MEDIA pause worked only on VW CNS2
Delphi (h425). The h602 fix for any head unit never reached main.

## Decision

Calls are reported on 20082122 too: the `huVwCns3_20082122` flag, the common signal `huReportsCalls` = Delphi or CNS3
20082122. Other head units are unchanged: workarounds only for the specific head unit (ADR 0006). Test h1239test1, the
user: "everything works".
