# 0131. Resume the last map or app after a short break

Status: accepted

## Context

An engineering review (item I08) found that every new car session starts from home: after a short stop (fuel, a USB
cable jolt, the head unit restarting on engine start) the driver has to find the map or the app again while the car is
moving. The launcher state lives in the process (`LauncherModel`), so it survives Activity recreation, but not a process
restart, which is common between sessions.

## Decision

- Each change of the launcher area stores a resumable form of it ([ResumeLogic.encode]): the navigator window or an app
  window ("pkg/cls"); home and launcher screens (settings, app list, players) store nothing.
- When the launcher leaves the car screen (`onPause`), the wall-clock time is stored.
- On a fresh process, after the first app catalog load (the effective navigator and the installed components are known
  only then), the stored area is opened if the break was at most 30 minutes, the app or navigator is still installed and
  the user has not already left home. An app is opened through `LauncherActions.openApp`, so debounce, launch lock and
  the navigator rule apply as for a tap. A longer break is a new trip and starts from home.
- No setting and no UI: the behaviour is what a driver expects from a car screen. Logged as `LAUNCHER возобновление`.

## Consequences

- Wall-clock time: a clock moving backwards between sessions starts from home.
- Not checked in a car: whether 30 minutes is the right limit; an app that crashes on start is still handled by the
  usual "gone" path, which returns home and clears the stored area.
