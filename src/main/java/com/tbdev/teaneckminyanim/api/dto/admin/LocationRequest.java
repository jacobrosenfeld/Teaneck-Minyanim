package com.tbdev.teaneckminyanim.api.dto.admin;

import io.swagger.v3.oas.annotations.media.Schema;

/** Body for creating or renaming a location. */
@Schema(description = "Create or rename a location.")
public record LocationRequest(
        @Schema(description = "Location name, required, at most 255 characters, unique within the shul (case-insensitive)",
                example = "Beis Medrash") String name
) {
}
