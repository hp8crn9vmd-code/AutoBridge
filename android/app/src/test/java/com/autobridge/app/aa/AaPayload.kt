package com.autobridge.app.aa

import com.autobridge.app.PbField
import com.autobridge.app.PbReader
import java.io.ByteArrayOutputStream

/**
 * Test data: Android Auto ch9/ch10 messages (protobuf) and their parsing into the [AaMediaStatus], [AaNavTurn] etc. models.
 * The AA stack is removed (ADR 0108), but [MetaRelay] still receives these models (desktop, navigator), and its tests
 * are easier to feed with the same messages that used to come from AA.
 */
/** Hand-written protobuf (proto2) for AAP: varints, strings and nested messages; fields are written in call order. */
class AapPb {
    private val out = ByteArrayOutputStream()

    private fun raw(value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    private fun tag(field: Int, wire: Int) = raw(((field shl 3) or wire).toLong())

    /** Any varint type (int32/enum/bool/uint). A negative Int is sign-extended: 10 bytes, as in protoc. */
    fun v(field: Int, value: Long): AapPb {
        tag(field, 0)
        raw(value)
        return this
    }

    fun v(field: Int, value: Int): AapPb = v(field, value.toLong())

    fun bool(field: Int, value: Boolean): AapPb = v(field, if (value) 1 else 0)

    fun bytes(field: Int, b: ByteArray): AapPb {
        tag(field, 2)
        raw(b.size.toLong())
        out.write(b)
        return this
    }

    fun str(field: Int, s: String): AapPb = bytes(field, s.toByteArray(Charsets.UTF_8))

    fun msg(field: Int, m: AapPb): AapPb = bytes(field, m.toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()
}

/** Channel, type and protobuf bytes of an outgoing message. */

object AaPayload {
    private fun fields(p: ByteArray): List<PbField>? = PbReader.parse(p)
    private fun int(f: List<PbField>, n: Int): Int? = PbReader.int(f, n)
    private fun bool(f: List<PbField>, n: Int): Boolean? = int(f, n)?.let { it != 0 }
    private fun str(f: List<PbField>, n: Int): String? = PbReader.str(f, n)
    private fun blob(f: List<PbField>, n: Int): ByteArray? = f.firstOrNull { it.number == n && it.wire == 2 }?.data
    private fun sub(f: List<PbField>, n: Int): List<PbField>? = blob(f, n)?.let { PbReader.parse(it) }

    fun parseMediaStatus(p: ByteArray): AaMediaStatus? {
        val f = fields(p) ?: return null
        return AaMediaStatus(int(f, 1), str(f, 2), int(f, 3), bool(f, 4), bool(f, 5), bool(f, 6))
    }

    fun parseMediaMetadata(p: ByteArray): AaMediaMetadata? {
        val f = fields(p) ?: return null
        return AaMediaMetadata(str(f, 1), str(f, 2), str(f, 3), blob(f, 4), str(f, 5), int(f, 6), int(f, 7))
    }

    fun parseNavStatus(p: ByteArray): Int? = fields(p)?.let { int(it, 1) }

    /** Legacy 0x8004 NextTurnEvent{road 1, turn_side 2, event 3, image 4, turn_number 5, turn_angle 6}. */
    fun parseLegacyTurn(p: ByteArray): AaNavTurn? {
        val f = fields(p) ?: return null
        val event = int(f, 3) ?: 0
        val side = int(f, 2)
        return AaNavTurn(
            turnFromLegacy(event, side), str(f, 1) ?: "", "${legacyName(event)}/${sideName(side)}", int(f, 5), blob(f, 4),
            legacy = true,
        )
    }

    /** Legacy 0x8005 NextTurnDistanceEvent{distance_meters 1, time_to_turn_seconds 2, ...}. */
    fun parseLegacyDistance(p: ByteArray): AaNavDistance? {
        val f = fields(p) ?: return null
        val m = int(f, 1) ?: return null
        return AaNavDistance(m, int(f, 2), legacy = true)
    }

    /**
     * 0x8006 NavigationState{steps 1, destinations 2}: the next maneuver = the first step.
     * NavigationStep{maneuver 1 {type 1, roundabout_exit_number 2}, road 2 {name 1}, lanes 3, cue 4 {alternate_text 1}}.
     */
    fun parseNavState(p: ByteArray): AaNavTurn? {
        val f = fields(p) ?: return null
        val step = sub(f, 1) ?: return null
        val man = sub(step, 1)
        val type = man?.let { int(it, 1) } ?: 0
        val name = sub(step, 2)?.let { str(it, 1) }?.takeIf { it.isNotBlank() }
        val road = name ?: sub(step, 4)?.let { str(it, 1) }?.takeIf { it.isNotBlank() } ?: ""
        return AaNavTurn(turnFromManeuver(type), road, maneuverName(type), man?.let { int(it, 2) }, null, keyRoad = name ?: "")
    }

    /**
     * 0x8007 NavigationCurrentPosition{step_distance 1 {distance 1 {meters 1}, time_to_step_seconds 2},
     * destination_distances 2 {distance 1 {meters 1}}, current_road 3 {name 1}}. null if there is no distance to the step.
     */
    fun parseNavPosition(p: ByteArray): AaNavDistance? {
        val f = fields(p) ?: return null
        val sd = sub(f, 1) ?: return null
        val meters = sub(sd, 1)?.let { int(it, 1) } ?: return null
        val time = PbReader.all(sd, 2).firstOrNull { it.wire == 0 }?.num?.toInt()
        val dest = sub(f, 2)?.let { sub(it, 1) }?.let { int(it, 1) }
        val cur = sub(f, 3)?.let { str(it, 1) }
        return AaNavDistance(meters, time, dest, cur)
    }

    /** NavigationManeuver.NavigationType (0x8006) -> nextTurn. Unknown -> 1 (straight), as in Baidu. */
    fun turnFromManeuver(type: Int): Int = when (type) {
        1 -> AaMeta.T_START                                    // DEPART
        2 -> AaMeta.T_FRONT                                    // NAME_CHANGE
        3 -> AaMeta.T_BRANCH_LEFT_STRAIGHT                     // KEEP_LEFT
        4 -> AaMeta.T_BRANCH_RIGHT_STRAIGHT                    // KEEP_RIGHT
        5 -> AaMeta.T_LEFT_FRONT                               // TURN_SLIGHT_LEFT
        6 -> AaMeta.T_RIGHT_FRONT                              // TURN_SLIGHT_RIGHT
        7 -> AaMeta.T_LEFT                                     // TURN_NORMAL_LEFT
        8 -> AaMeta.T_RIGHT                                    // TURN_NORMAL_RIGHT
        9 -> AaMeta.T_LEFT_BACK                                // TURN_SHARP_LEFT
        10 -> AaMeta.T_RIGHT_BACK                              // TURN_SHARP_RIGHT
        11, 12, 19, 20 -> AaMeta.T_BACK                        // U_TURN_*, ON_RAMP_U_TURN_*
        13, 15, 17 -> AaMeta.T_LEFT_SIDE_IC                    // ON_RAMP_*_LEFT
        14, 16, 18 -> AaMeta.T_RIGHT_SIDE_IC                   // ON_RAMP_*_RIGHT
        21, 23 -> AaMeta.T_LEFT_SIDE                           // OFF_RAMP_*_LEFT
        22, 24 -> AaMeta.T_RIGHT_SIDE                          // OFF_RAMP_*_RIGHT
        25 -> AaMeta.T_BRANCH_LEFT                             // FORK_LEFT
        26 -> AaMeta.T_BRANCH_RIGHT                            // FORK_RIGHT
        27 -> AaMeta.T_LEFT_SIDE_MAIN                          // MERGE_LEFT
        28 -> AaMeta.T_RIGHT_SIDE_MAIN                         // MERGE_RIGHT
        29 -> AaMeta.T_FRONT                                   // MERGE_SIDE_UNSPECIFIED
        30, 32, 33, 34, 35 -> AaMeta.T_RING                    // ROUNDABOUT_ENTER(_AND_EXIT*)
        31 -> AaMeta.T_RING_OUT                                // ROUNDABOUT_EXIT
        36 -> AaMeta.T_FRONT                                   // STRAIGHT
        37, 38 -> AaMeta.T_IN_FERRY                            // FERRY_*
        39, 40, 41, 42 -> AaMeta.T_DEST                        // DESTINATION*
        else -> AaMeta.T_FRONT
    }

    /** Legacy NextTurnEnum (0x8004) x TurnSide (1 LEFT, 2 RIGHT, 3 UNSPECIFIED) -> nextTurn. */
    fun turnFromLegacy(event: Int, side: Int?): Int {
        val left = side == 1
        val right = side == 2
        fun lr(l: Int, r: Int, none: Int = AaMeta.T_FRONT) = if (left) l else if (right) r else none
        return when (event) {
            1 -> AaMeta.T_START                                        // DEPART
            2 -> AaMeta.T_FRONT                                        // NAME_CHANGE
            3 -> lr(AaMeta.T_LEFT_FRONT, AaMeta.T_RIGHT_FRONT)                // SLIGHT_TURN
            4 -> lr(AaMeta.T_LEFT, AaMeta.T_RIGHT)                            // TURN
            5 -> lr(AaMeta.T_LEFT_BACK, AaMeta.T_RIGHT_BACK)                  // SHARP_TURN
            6 -> AaMeta.T_BACK                                         // U_TURN
            7 -> lr(AaMeta.T_LEFT_SIDE_IC, AaMeta.T_RIGHT_SIDE_IC)            // ON_RAMP
            8 -> lr(AaMeta.T_LEFT_SIDE, AaMeta.T_RIGHT_SIDE)                  // OFF_RAMP
            9 -> lr(AaMeta.T_BRANCH_LEFT, AaMeta.T_BRANCH_RIGHT, AaMeta.T_BRANCH_CENTER) // FORK
            10 -> lr(AaMeta.T_LEFT_SIDE_MAIN, AaMeta.T_RIGHT_SIDE_MAIN)       // MERGE
            11, 13 -> AaMeta.T_RING                                    // ROUNDABOUT_ENTER(_AND_EXIT)
            12 -> AaMeta.T_RING_OUT                                    // ROUNDABOUT_EXIT
            14 -> AaMeta.T_FRONT                                       // STRAIGHT
            16, 17 -> AaMeta.T_IN_FERRY                                // FERRY_*
            19 -> AaMeta.T_DEST                                        // DESTINATION
            else -> AaMeta.T_FRONT
        }
    }

    private val MANEUVER_NAMES = arrayOf(
        "UNKNOWN", "DEPART", "NAME_CHANGE", "KEEP_LEFT", "KEEP_RIGHT", "TURN_SLIGHT_LEFT", "TURN_SLIGHT_RIGHT",
        "TURN_NORMAL_LEFT", "TURN_NORMAL_RIGHT", "TURN_SHARP_LEFT", "TURN_SHARP_RIGHT", "U_TURN_LEFT", "U_TURN_RIGHT",
        "ON_RAMP_SLIGHT_LEFT", "ON_RAMP_SLIGHT_RIGHT", "ON_RAMP_NORMAL_LEFT", "ON_RAMP_NORMAL_RIGHT", "ON_RAMP_SHARP_LEFT",
        "ON_RAMP_SHARP_RIGHT", "ON_RAMP_U_TURN_LEFT", "ON_RAMP_U_TURN_RIGHT", "OFF_RAMP_SLIGHT_LEFT", "OFF_RAMP_SLIGHT_RIGHT",
        "OFF_RAMP_NORMAL_LEFT", "OFF_RAMP_NORMAL_RIGHT", "FORK_LEFT", "FORK_RIGHT", "MERGE_LEFT", "MERGE_RIGHT",
        "MERGE_SIDE_UNSPECIFIED", "ROUNDABOUT_ENTER", "ROUNDABOUT_EXIT", "ROUNDABOUT_ENTER_AND_EXIT_CW",
        "ROUNDABOUT_ENTER_AND_EXIT_CW_WITH_ANGLE", "ROUNDABOUT_ENTER_AND_EXIT_CCW", "ROUNDABOUT_ENTER_AND_EXIT_CCW_WITH_ANGLE",
        "STRAIGHT", "FERRY_BOAT", "FERRY_TRAIN", "DESTINATION", "DESTINATION_STRAIGHT", "DESTINATION_LEFT", "DESTINATION_RIGHT",
    )

    fun maneuverName(t: Int) = MANEUVER_NAMES.getOrNull(t) ?: "?$t"

    private fun legacyName(e: Int) = when (e) {
        0 -> "UNKNOWN"; 1 -> "DEPART"; 2 -> "NAME_CHANGE"; 3 -> "SLIGHT_TURN"; 4 -> "TURN"; 5 -> "SHARP_TURN"
        6 -> "U_TURN"; 7 -> "ON_RAMP"; 8 -> "OFF_RAMP"; 9 -> "FORK"; 10 -> "MERGE"; 11 -> "ROUNDABOUT_ENTER"
        12 -> "ROUNDABOUT_EXIT"; 13 -> "ROUNDABOUT_ENTER_AND_EXIT"; 14 -> "STRAIGHT"; 16 -> "FERRY_BOAT"
        17 -> "FERRY_TRAIN"; 19 -> "DESTINATION"; else -> "?$e"
    }

    private fun sideName(s: Int?) = when (s) {
        1 -> "LEFT"; 2 -> "RIGHT"; 3 -> "UNSPECIFIED"; null -> "-"; else -> "?$s"
    }

}
