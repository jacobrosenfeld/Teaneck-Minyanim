package com.tbdev.teaneckminyanim.api.dto.admin;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** Body of {@code POST /api/v1/organizations/{idOrSlug}/overrides/batch}. */
@Schema(description = "Many overrides at once. Each row has the same fields as a single create and may span a date "
        + "range. All rows are validated first; if any is invalid nothing is written.")
public record OverrideBatchRequest(
        @Schema(description = "1 to 500 rows; at most 2000 days in total and 62 days per row",
                requiredMode = Schema.RequiredMode.REQUIRED) List<OverrideCreateRequest> rows,
        @Schema(description = "true validates and reports what would happen without writing anything. Defaults to false")
        Boolean dryRun) {
}
