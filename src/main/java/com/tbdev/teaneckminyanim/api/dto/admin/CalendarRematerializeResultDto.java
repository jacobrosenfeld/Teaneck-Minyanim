package com.tbdev.teaneckminyanim.api.dto.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tbdev.teaneckminyanim.service.CalendarAdminService;
import io.swagger.v3.oas.annotations.media.Schema;

/** What a rematerialization covered. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Result of rebuilding the materialized calendar")
public record CalendarRematerializeResultDto(
        @Schema(description = "The shul rebuilt; absent for the all-shuls run") String organizationId,
        @Schema(description = "First date of the rebuilt window", example = "2026-11-11") String windowStart,
        @Schema(description = "Last date of the rebuilt window", example = "2027-01-27") String windowEnd) {

    public static CalendarRematerializeResultDto from(CalendarAdminService.RematerializeOutcome outcome) {
        return new CalendarRematerializeResultDto(outcome.organizationId(), outcome.windowStart().toString(),
                outcome.windowEnd().toString());
    }
}
