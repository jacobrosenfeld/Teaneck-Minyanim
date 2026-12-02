package com.tbdev.teaneckminyanim.api.dto.admin;

import com.tbdev.teaneckminyanim.model.Location;
import io.swagger.v3.oas.annotations.media.Schema;

/** A location of a shul. */
@Schema(description = "A location (room) of a shul, with the number of minyanim that use it.")
public record LocationDto(
        String id,
        @Schema(example = "Main Sanctuary") String name,
        @Schema(description = "How many of the shul's minyanim, enabled or not, are held here") long minyanCount
) {
    public static LocationDto from(Location location, long minyanCount) {
        return new LocationDto(location.getId(), location.getName(), minyanCount);
    }
}
