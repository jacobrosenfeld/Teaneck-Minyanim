package com.tbdev.teaneckminyanim.service;

import com.tbdev.teaneckminyanim.enums.Nusach;
import com.tbdev.teaneckminyanim.minyan.MinyanDay;
import com.tbdev.teaneckminyanim.minyan.MinyanTime;
import com.tbdev.teaneckminyanim.minyan.MinyanType;

import java.util.Map;

/**
 * A new minyan rule.
 *
 * @param type       required
 * @param locationId required; must belong to the shul
 * @param nusach     optional; null uses the shul's nusach, or UNSPECIFIED
 * @param notes      optional; blank means none
 * @param whatsapp   optional; blank means none
 * @param enabled    null means enabled
 * @param slots      required: all 11 days must be present (use an empty {@link MinyanTime} for no minyan)
 */
public record MinyanCreateCommand(
        MinyanType type,
        String locationId,
        Nusach nusach,
        String notes,
        String whatsapp,
        Boolean enabled,
        Map<MinyanDay, MinyanTime> slots
) {
}
