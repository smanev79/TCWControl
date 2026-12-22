package com.tcwcontrol.core.net

import com.tcwcontrol.core.model.DeviceFamily

enum class RelayAction { ON, OFF, PULSE }

/**
 * Builds the status.xml query that controls a relay. The device families use different syntax:
 *  - modern (TCW241 manual, section 8.2.3): ron/rof/rpl=n where n is a bit mask (R1=1, R2=2, R3=4, R4=8);
 *    firmware 3.x devices are assumed to use the same commands (not yet verified on a device);
 *  - classic CM: rN=1 / rN=0 / plN=1;
 *  - TCW240B has the modern status.xml layout but takes the classic commands (checked on a
 *    TCW240B with firmware 1.19: r1=1, r1=0 and pl1=1 work, ron/rof/rpl do nothing).
 */
object RelayCommand {
    fun query(family: DeviceFamily, relayIndex: Int, action: RelayAction, model: String = ""): String {
        require(relayIndex >= 1) { "Relay index starts at 1" }
        val syntax = if (model.trim().startsWith("TCW240", ignoreCase = true)) DeviceFamily.CLASSIC else family
        return when (syntax) {
            DeviceFamily.MODERN, DeviceFamily.CHANNELS -> {
                val mask = 1 shl (relayIndex - 1)
                when (action) {
                    RelayAction.ON -> "ron=$mask"
                    RelayAction.OFF -> "rof=$mask"
                    RelayAction.PULSE -> "rpl=$mask"
                }
            }
            DeviceFamily.CLASSIC -> when (action) {
                RelayAction.ON -> "r$relayIndex=1"
                RelayAction.OFF -> "r$relayIndex=0"
                RelayAction.PULSE -> "pl$relayIndex=1"
            }
        }
    }
}
