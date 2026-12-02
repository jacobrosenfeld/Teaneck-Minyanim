package com.tbdev.teaneckminyanim.api.dto.admin;

import com.tbdev.teaneckminyanim.enums.Nusach;
import com.tbdev.teaneckminyanim.minyan.MinyanDay;
import com.tbdev.teaneckminyanim.minyan.MinyanTime;
import com.tbdev.teaneckminyanim.minyan.MinyanType;
import com.tbdev.teaneckminyanim.service.MinyanCreateCommand;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/** Body for creating a minyan rule. */
@Schema(description = "A new minyan rule. A schedule slot you leave out means no minyan that day.")
public record MinyanCreateRequest(
        @Schema(description = "SHACHARIS, MINCHA, MAARIV, MINCHA_MAARIV, SELICHOS, SELICHOS_SHACHARIS or MEGILA_READING", example = "SHACHARIS") String type,
        @Schema(description = "A location that belongs to this shul") String locationId,
        MinyanScheduleDto schedule,
        @Schema(description = "ASHKENAZ, SEFARD, EDOT_HAMIZRACH, ARIZAL or UNSPECIFIED. Defaults to the shul's nusach.", example = "ASHKENAZ") String nusach,
        @Schema(description = "Public notes, up to 255 characters") String notes,
        @Schema(description = "WhatsApp contact or group link, up to 255 characters") String whatsapp,
        @Schema(description = "Show the minyan publicly. Defaults to true.") Boolean enabled
) {
    /**
     * @throws IllegalArgumentException with a message that is safe to show to API clients
     */
    public MinyanCreateCommand toCommand() {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("A minyan type is required.");
        }
        MinyanType parsedType;
        try {
            parsedType = MinyanType.valueOf(type.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid type. Use SHACHARIS, MINCHA, MAARIV, MINCHA_MAARIV, SELICHOS, SELICHOS_SHACHARIS or MEGILA_READING.");
        }
        Nusach parsedNusach = null;
        if (nusach != null) {
            parsedNusach = Nusach.fromString(nusach.trim());
            if (parsedNusach == null) {
                throw new IllegalArgumentException("Invalid nusach. Use ASHKENAZ, SEFARD, EDOT_HAMIZRACH, ARIZAL or UNSPECIFIED.");
            }
        }
        Map<MinyanDay, MinyanTime> slots = schedule == null ? new java.util.EnumMap<>(MinyanDay.class) : new java.util.EnumMap<>(schedule.toSlots());
        for (MinyanDay day : MinyanDay.values()) {
            slots.computeIfAbsent(day, d -> new MinyanTime());
        }
        return new MinyanCreateCommand(parsedType, locationId, parsedNusach, notes, whatsapp, enabled, slots);
    }
}
