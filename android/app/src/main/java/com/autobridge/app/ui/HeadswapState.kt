package com.autobridge.app.ui

/** Общие значения главного экрана (герой-карточка и этапы), их использует DesktopHomeLogic. */
enum class Phase { OFF, WAITING, CONNECTED, RECONNECTING, PARKED, ERROR }

enum class StageState { DONE, ACTIVE, PAUSE, ERR, TODO, PEND }

enum class Tone { PRI, OK, WARN, ERR }

enum class HeroIcon { POWER, PLUG, CAR, CAR_USB, CAR_WIFI, REFRESH, ALERT, KEY }
