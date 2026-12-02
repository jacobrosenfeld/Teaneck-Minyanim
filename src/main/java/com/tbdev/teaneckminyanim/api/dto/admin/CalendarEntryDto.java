package com.tbdev.teaneckminyanim.api.dto.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** An imported calendar entry as exposed by the admin API. Never carries the entity or its raw import text. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "An entry imported from the shul's external calendar")
public record CalendarEntryDto(
        @Schema(description = "Entry id", example = "1042") String id,
        @Schema(description = "ISO date", example = "2026-12-14") String date,
        @Schema(description = "24-hour HH:mm; absent for an all-day entry", example = "18:45") String startTime,
        @Schema(description = "Title as imported", example = "Mincha/Maariv") String title,
        @Schema(description = "Classification the importer assigned", example = "MINCHA_MAARIV",
                allowableValues = {"SHACHARIS", "MINCHA", "MAARIV", "MINCHA_MAARIV", "SELICHOS", "MEGILA_READING",
                        "NON_MINYAN", "OTHER"}) String classification,
        @Schema(description = "Whether the entry shows on the schedule") boolean enabled,
        @Schema(description = "True once an admin enabled or disabled it, so imports keep that choice") boolean enabledManuallySet,
        @Schema(description = "Location name") String location,
        @Schema(description = "True once an admin set the location, so imports keep it") boolean locationManuallyEdited,
        @Schema(description = "Classifier notes, such as qualifiers and the Shkiya time") String notes,
        @Schema(description = "True when the source calendar no longer lists this entry") boolean sourceDeleted,
        @Schema(description = "Username that last edited the entry by hand") String editedBy,
        @Schema(description = "ISO local date-time of the last manual edit (site time zone)") String editedAt) {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    public static CalendarEntryDto from(OrganizationCalendarEntry entry) {
        LocalTime time = entry.getStartTime() != null ? entry.getStartTime()
                : entry.getStartDatetime() != null ? entry.getStartDatetime().toLocalTime() : null;
        return new CalendarEntryDto(
                entry.getId() == null ? null : String.valueOf(entry.getId()),
                entry.getDate() == null ? null : entry.getDate().toString(),
                time == null ? null : time.format(HH_MM),
                entry.getTitle(),
                entry.getClassification() == null ? null : entry.getClassification().name(),
                entry.isEnabled(),
                entry.isEnabledManuallySet(),
                entry.getLocation(),
                entry.isLocationManuallyEdited(),
                entry.getNotes(),
                entry.isSourceDeleted(),
                entry.getManuallyEditedBy(),
                entry.getManuallyEditedAt() == null ? null : entry.getManuallyEditedAt().toString());
    }
}
