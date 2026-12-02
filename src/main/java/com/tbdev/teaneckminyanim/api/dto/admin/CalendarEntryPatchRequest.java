package com.tbdev.teaneckminyanim.api.dto.admin;

import io.swagger.v3.oas.annotations.media.Schema;

/** Partial update of an imported calendar entry. At least one field is required. */
@Schema(description = "Partial update. Send at least one field.")
public record CalendarEntryPatchRequest(
        @Schema(description = "true shows the entry on the schedule, false hides it. An import will not undo this.")
        Boolean enabled,
        @Schema(description = "ID of one of the shul's locations; an empty string clears the location. "
                + "An import will not overwrite it.", example = "LOC-A1")
        String locationId) {
}
