package com.tbdev.teaneckminyanim.api.dto.admin;

import com.tbdev.teaneckminyanim.service.CalendarAdminService;
import io.swagger.v3.oas.annotations.media.Schema;

/** Counts from a calendar import. */
@Schema(description = "Result of a calendar import")
public record CalendarImportResultDto(
        @Schema(description = "Entries found in the source calendar") int totalParsed,
        @Schema(description = "Entries created") int newEntries,
        @Schema(description = "Existing entries refreshed") int updatedEntries,
        @Schema(description = "Entries skipped as duplicates") int duplicatesSkipped,
        @Schema(description = "Entries the source calendar no longer lists, now disabled") int disabledMissingEntries,
        @Schema(description = "Reimport only: entries deleted before importing") long deletedEntries,
        @Schema(description = "Reimport only: materialized imported events deleted before importing") long deletedMaterializedEvents) {

    public static CalendarImportResultDto from(CalendarAdminService.ImportOutcome outcome) {
        return new CalendarImportResultDto(outcome.totalParsed(), outcome.newEntries(), outcome.updatedEntries(),
                outcome.duplicatesSkipped(), outcome.disabledMissingEntries(), outcome.deletedEntries(),
                outcome.deletedMaterializedEvents());
    }
}
