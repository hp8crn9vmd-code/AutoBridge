package com.autobridge.app.ui

/** Shared home screen values (hero card and stages), used by DesktopHomeLogic. */
enum class Phase { OFF, WAITING, CONNECTED, RECONNECTING, PARKED, ERROR }

enum class StageState { DONE, ACTIVE, PAUSE, ERR, TODO, PEND }

enum class Tone { PRI, OK, WARN, ERR }

enum class HeroIcon { POWER, PLUG, CAR, CAR_USB, CAR_WIFI, REFRESH, ALERT, KEY }
