# 0127. AutoBridge touches only its own tasks

Status: accepted

## Context

An engineering review of the app layer found that AutoBridge closed or moved tasks on the phone screen by package name
alone: before every Gemini question it closed Google Maps and YouTube Music on the phone, it closed every Google app task
before launching Gemini, the Alice catcher pulled any Yandex task off the phone into its panel, and after a route from Alice
it closed the navigator task that became top on the phone. When those were the user's own tasks (music playing, a route on
the phone, Gemini opened by hand), AutoBridge killed or stole them. A package name does not prove who opened a task.

## Decision

- `dex/TaskOwnership.mayTouch` is the one rule. A task on AutoBridge's own displays (desktop, app windows, assistant panel)
  is AutoBridge's. A task on the phone screen (display 0) is AutoBridge's only if its action created it: the task is absent
  from the snapshot taken just before the action, or it was claimed (a new phone task right after AutoBridge called the
  assistant: its answer). A task on any other display or an unknown one is never touched.
- `PhoneAssistant.watch` snapshots tasks before the assistant launch (`EmbedHost`), claims the assistant's new tasks and
  moves only those; `clearPackage`, `closePhonePackage` and `closePhoneTasks` close only tasks `mayTouch` allows; the app-slot
  pullback moves only from AutoBridge's displays. A refused task is logged: `… открыта пользователем: не закрываю (ADR 0127)`.

## Consequences

- The user's phone apps survive AutoBridge's assistant flows.
- Trade-offs, not tested in a car: if the user already had Gemini's main window, Maps or YouTube Music open on the phone,
  Gemini may answer into that window or task (as text, or a route on the phone) instead of AutoBridge's flow; if Yandex was
  already open on the phone, Alice may stay there instead of moving into the panel. The log line above shows when that
  happened.
