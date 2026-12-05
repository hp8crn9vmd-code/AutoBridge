# 0053. Do not reconnect an already-up car Wi-Fi through a specifier

- Status: accepted
- Date: 2026-11-18
- Sources: log `logs/headswap-20261118-192918` (VW ID.Unyx, Samsung SM-S918B, Android 17),
  `link/car/CarNetwork.kt`, `CarNetPolicy.sameCarLan`, review of PR 250

## Context

On the Unyx every wireless connection created a new CarLife device in the car's menu with the same phone name. In the
13:13 log the phone was already in the head unit's network (`10.173.189.63`), `sta-concurrency local=false`. Right after
`car-request` that network disappeared and the specifier brought up another one (`10.173.189.58`). WifiNetworkSpecifier
has no MAC setting: it is a separate profile, and "device MAC" in the saved network does not apply to it. For the rest
of the day sessions alternated between `.63` and `.58`.

## Decision

The car network is recognised by addresses, not by name. After a successful join we remember the phone's IPv4, the
prefix length and the gateway (`CarWifi`). On Android 13+ the SSID in a `NetworkCapabilities` snapshot is empty, and we
will not bring back the location permission.

If the current Wi-Fi without validated internet (no `VALIDATED`) is already in that subnet (prefix no shorter than /16)
or has the same gateway, the network is held through `requestNetwork` with `TRANSPORT_WIFI` and without
`NET_CAPABILITY_INTERNET`, without a specifier. Validated internet rules out a home router in the same `192.168.1.0/24`
as many head units. We look at `VALIDATED` specifically: the head-unit network saved by the system carries `INTERNET`
even without internet. The SSID is not compared; only the subnet decides. A foreign network in this callback is
released, and then the specifier goes. While the unvalidated Wi-Fi has no IPv4 we wait for DHCP up to 4 s on our own
timer (the `requestNetwork` timeout will not fire if the network already matched) instead of opening a second
connection. `onAvailable` goes through a handler so as not to re-enter the request from `restartForCarNet`. The
specifier is still needed when no subnet is remembered or the phone is not in it yet.

## Alternatives

- WifiNetworkSuggestion with a persistent random MAC. A suggestion cannot use the factory MAC, and a head-unit network
  without internet often does not connect by itself. A second profile next to the already-saved network would add yet
  another MAC.
- Changing the specifier's MAC through a hidden field. At targetSdk 37 hidden API is closed to apps.

## Consequences

The first join, when the subnet is not remembered yet or the phone is not in the car network, still goes through the
specifier and may create a new device once. Later drives keep the same subnet and the same MAC. The network name is not
written to WL; holding shows as `held=lan`. The log before this change has no such marker: the `10.173.189.63` →
`10.173.189.58` switch there is exactly the bug.
