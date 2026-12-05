package com.autobridge.app.aa

/**
 * Флаги конкретных ГУ на одну CarLife-сессию (ADR 0122, шаг 1). Ставятся в [AaBridgeCore] по HU_INFO /
 * STATISTIC_INFO (и пресетом машины); [reset] в `attach()` сбрасывает все сразу - новый флаг не забудется.
 */
class HuQuirks {
    @Volatile var huDesayG6S = false  // ГУ Desay G6S (Mazda CX-5): NAVI=1 глушит штатное радио, маршрутный NAVI не шлём
    @Volatile var huHondaVezel = false  // Honda Vezel (channel 20832125): кнопка звука на ГУ шлёт MUSIC=0/1, на MUSIC=1 возвращаем play
    @Volatile var huToyotaDesay = false  // Toyota Desay G6SA (2105xxxx, h1334): после звонка ГУ сама шлёт MUSIC=1, на него возвращаем play
    @Volatile var huHonda20772104 = false  // Honda Civic 2021 (channel 20772104, h629): после задней AA встаёт на паузу извне, ГУ тут же просит MUSIC=1
    @Volatile var huHonda = false  // Honda (STATISTIC_INFO channel 2077xxxx/2083xxxx, HU_INFO пустой): roadName на приборке режется по байтам и клеткам
    @Volatile var huVwBt1420 = false  // VW BT 1420 (Павел, канал 20082138): по воздуху без heartbeat на PAUSE рвёт CarLife через ~1 мин
    @Volatile var huVwCns2Delphi = false  // VW CNS2 Delphi 20082114 (h425): речь AA в голосовой сессии молчит в TTS, шлём в VR
    @Volatile var huVwCns3_20082122 = false  // VW CNS3 20082122 (Tharu XR, h602/h1239): звонок по флажку сообщаем ГУ, как на Delphi
    @Volatile var huIdleVideoHeartbeat = false  // 20082114 (h425), Skoda CNS3 21290002 (h625): без видео 5-6 с рвёт USB и вне PAUSE
    @Volatile var huVw20082120 = false  // VW (STATISTIC_INFO channel 20082120 h93, 20082122 h222): без heartbeat рвёт USB через 3,7-5,6 с PAUSE
    @Volatile var huVw20082138 = false  // VW ID (channel 20082138 кроме "VW BT 1420"; ID.6 Crozz: 20082128 + "VW BT 9491"; пресет ID. UNYX): IDR > ~600 КиБ рвёт USB EIO
    @Volatile var huKia20032131 = false  // Kia Seltos sm6150 (channel 20032131, h672): кнопка трубки на руле = LAUNCH_MODE_PHONE
    @Volatile var huHyundaiCn7 = false  // ГУ Hyundai CN7 (product wp_cn7cpe_cn, h218): в режиме «Авто» музыка 32 кГц с ресэмплом 48→32
    @Volatile var huPioneerRm56 = false  // ГУ Pioneer RM56E8B (Dongfeng DF6, h277): 4-5 Мбит/с рвут USB EIO за 25-30 с, живёт на ~1 Мбит/с и fps ≤ 15
    @Volatile var huMazda20622111 = false  // Mazda Connect 2 из Китая (channel 20622111, h238/h359): VIDEO_DATA > ~16 КиБ вешает чтение USB
    @Volatile var huSemidriveX9 = false  // Honda CR-V 6 SEMIDRIVE X9 (channel 21580005, h219/h606): иконку на приборке обновляет только повтор MEDIA_INFO
    @Volatile var huHonda20772122 = false  // Honda XR-V 2022 (channel 20772122, h1235): IDR ≥ ~600 КиБ - ГУ сбрасывает USB (EIO)
    @Volatile var huBonAuto20362105 = false  // Bon-Auto (Mitsubishi Outlander, channel 20362105, h1063/h1111): низ кадра - каша при любом разрешении, EIO; пробуем потолок битрейта
    @Volatile var huMobisNx4c = false  // Hyundai Tucson NX4 (Mobis CCNC, channel 20022188, h242): всё как у Baidu (запись AOA, keepalive, MIC, энкодер 20 fps)

    fun reset() {
        huDesayG6S = false
        huHondaVezel = false
        huToyotaDesay = false
        huHonda20772104 = false
        huHonda = false
        huVwBt1420 = false
        huVwCns2Delphi = false
        huVwCns3_20082122 = false
        huIdleVideoHeartbeat = false
        huVw20082120 = false
        huVw20082138 = false
        huKia20032131 = false
        huHyundaiCn7 = false
        huPioneerRm56 = false
        huMazda20622111 = false
        huSemidriveX9 = false
        huHonda20772122 = false
        huBonAuto20362105 = false
        huMobisNx4c = false
    }
}
