package com.tbdev.teaneckminyanim.api.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.tbdev.teaneckminyanim.api.ApiException;
import com.tbdev.teaneckminyanim.api.OpenApiConfig;
import com.tbdev.teaneckminyanim.api.dto.ApiResponse;
import com.tbdev.teaneckminyanim.api.dto.admin.CalendarEntryDto;
import com.tbdev.teaneckminyanim.api.dto.admin.CalendarEntryPatchRequest;
import com.tbdev.teaneckminyanim.api.dto.admin.CalendarImportResultDto;
import com.tbdev.teaneckminyanim.api.dto.admin.CalendarRematerializeResultDto;
import com.tbdev.teaneckminyanim.enums.ApiScope;
import com.tbdev.teaneckminyanim.model.Organization;
import com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry;
import com.tbdev.teaneckminyanim.model.TNMUser;
import com.tbdev.teaneckminyanim.security.AdminAction;
import com.tbdev.teaneckminyanim.service.CalendarAdminService;
import com.tbdev.teaneckminyanim.service.CalendarEntryNotFoundException;
import com.tbdev.teaneckminyanim.service.OrganizationService;
import com.tbdev.teaneckminyanim.service.auth.ApiAuthorizationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Admin API for the imported calendar.
 *
 * <pre>
 * GET   /api/v1/organizations/{idOrSlug}/calendar-entries?start&amp;end   imported entries (schedule:read)
 * PATCH /api/v1/organizations/{idOrSlug}/calendar-entries/{entryId}  enable/disable and/or set the location (calendar:write)
 * POST  /api/v1/organizations/{idOrSlug}/calendar/import             import now (calendar:write)
 * POST  /api/v1/organizations/{idOrSlug}/calendar/reimport-all       delete and reimport (calendar:write)
 * POST  /api/v1/organizations/{idOrSlug}/calendar/rematerialize      rebuild the shul's calendar (calendar:write)
 * POST  /api/v1/calendar/rematerialize-all                           rebuild every shul (calendar:write, super admin)
 * </pre>
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Admin: Calendar", description = "Manage a shul's imported calendar. Requires a bearer token (API key or app token).")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class CalendarAdminApiController {

    private static final String IMPORT_FAILED = "IMPORT_FAILED";

    private final OrganizationService organizationService;
    private final CalendarAdminService calendarAdminService;
    private final ApiAuthorizationService apiAuthorizationService;

    @GetMapping("/organizations/{idOrSlug}/calendar-entries")
    @Operation(summary = "List imported calendar entries",
            description = "Entries imported from the shul's external calendar with a date in start..end (inclusive, at most "
                    + "62 days), ordered by date then time. Includes disabled entries and entries the source calendar "
                    + "dropped. Requires the schedule:read scope.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The entries; meta has start, end and count"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "VALIDATION_ERROR: missing or bad dates, or a range over 62 days"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown or disabled shul")
    })
    public ResponseEntity<ApiResponse<List<CalendarEntryDto>>> list(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug,
            @Parameter(description = "First date, ISO YYYY-MM-DD", example = "2026-12-01", required = true)
            @RequestParam(required = false) String start,
            @Parameter(description = "Last date, ISO YYYY-MM-DD", example = "2026-12-31", required = true)
            @RequestParam(required = false) String end) {
        Organization org = authorize(ApiScope.SCHEDULE_READ, idOrSlug);
        LocalDate from = parseDate(start, "start");
        LocalDate to = parseDate(end, "end");
        List<CalendarEntryDto> rows = guard(() -> calendarAdminService.listEntries(org.getId(), from, to))
                .stream().map(CalendarEntryDto::from).toList();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("start", from.toString());
        meta.put("end", to.toString());
        meta.put("count", rows.size());
        return ResponseEntity.ok(ApiResponse.ok(rows, meta));
    }

    @PatchMapping("/organizations/{idOrSlug}/calendar-entries/{entryId}")
    @AdminAction({"calendar-entry.toggle", "calendar-entry.update-location"})
    @Operation(summary = "Enable, disable or relocate an imported entry",
            description = "Partial update: send `enabled` and/or `locationId` (at least one). `enabled` shows or hides the entry "
                    + "on the public schedule; the choice is remembered, so later imports keep it, and enabling an entry the "
                    + "source calendar dropped restores it. `locationId` must be one of the shul's locations; an empty string "
                    + "clears it. A set location is protected from later imports. The public schedule updates immediately. "
                    + "Requires the calendar:write scope.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The updated entry"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "VALIDATION_ERROR: empty body, unknown field, or a location that is not in this shul"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown shul, or no such entry in this shul")
    })
    public ResponseEntity<ApiResponse<CalendarEntryDto>> patchEntry(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug,
            @Parameter(description = "Calendar entry ID", example = "1042") @PathVariable String entryId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(schema = @Schema(implementation = CalendarEntryPatchRequest.class)))
            @RequestBody JsonNode rawBody) {
        Organization org = authorize(ApiScope.CALENDAR_WRITE, idOrSlug);
        CalendarEntryPatchRequest body = StrictJsonBody.read(rawBody, CalendarEntryPatchRequest.class);
        if (body.enabled() == null && body.locationId() == null) {
            throw ApiException.validation("Send at least one of: enabled, locationId.");
        }
        TNMUser user = apiAuthorizationService.require(ApiScope.CALENDAR_WRITE, org.getId());
        Long id = parseEntryId(entryId);

        OrganizationCalendarEntry result = null;
        // The location can be rejected, so it goes first: a bad request then changes nothing.
        if (body.locationId() != null) {
            result = guard(() -> calendarAdminService.setEntryLocation(org.getId(), id, body.locationId(), user.getUsername()));
        }
        if (body.enabled() != null) {
            result = guard(() -> calendarAdminService.setEntryEnabled(org.getId(), id, body.enabled(), user.getUsername()));
        }
        return ResponseEntity.ok(ApiResponse.ok(CalendarEntryDto.from(result)));
    }

    @PostMapping("/organizations/{idOrSlug}/calendar/import")
    @AdminAction("calendar.import")
    @Operation(summary = "Import the shul's calendar now",
            description = "Fetches the shul's external calendar and updates its imported entries; entries you edited by hand keep "
                    + "your edits. SYNCHRONOUS: the request waits for the fetch (up to 30 seconds) and can take tens of seconds. "
                    + "Needs the Manager role (or a super admin) and the calendar:write scope. The shul must have a calendar URL.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Imported; the body has the counts"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "VALIDATION_ERROR: the shul has no calendar URL configured"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN (including a plain user)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown or disabled shul"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "502", description = "IMPORT_FAILED: the calendar could not be fetched or read")
    })
    public ResponseEntity<ApiResponse<CalendarImportResultDto>> importCalendar(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug) {
        Organization org = authorize(ApiScope.CALENDAR_WRITE, idOrSlug);
        return importResponse(guard(() -> calendarAdminService.importNow(org.getId())));
    }

    @PostMapping("/organizations/{idOrSlug}/calendar/reimport-all")
    @AdminAction("calendar.reimport-all")
    @Operation(summary = "Delete and reimport the shul's calendar",
            description = "Deletes every imported entry of the shul, including manual enable/disable and location edits, then imports "
                    + "afresh. SYNCHRONOUS: can take tens of seconds. It is not atomic: if the fetch fails after the deletion, the "
                    + "shul is left without imported entries until the next successful import. Needs the Manager role (or a super "
                    + "admin) and the calendar:write scope. The shul must have a calendar URL (checked before anything is deleted).")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Reimported; the body has the counts, including deletedEntries"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "VALIDATION_ERROR: the shul has no calendar URL configured"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN (including a plain user)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown or disabled shul"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "502", description = "IMPORT_FAILED: the calendar could not be fetched or read (entries were already deleted)")
    })
    public ResponseEntity<ApiResponse<CalendarImportResultDto>> reimportAll(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug) {
        Organization org = authorize(ApiScope.CALENDAR_WRITE, idOrSlug);
        return importResponse(guard(() -> calendarAdminService.reimportAll(org.getId())));
    }

    @PostMapping("/organizations/{idOrSlug}/calendar/rematerialize")
    @AdminAction("calendar-event.rematerialize")
    @Operation(summary = "Rebuild the shul's calendar",
            description = "Rebuilds the shul's materialized calendar from its minyan rules and imported entries for the rolling "
                    + "window (3 weeks back, 8 ahead). Manual overrides and imported events are kept. Synchronous. "
                    + "Requires the calendar:write scope.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Rebuilt; the body has the window"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown or disabled shul")
    })
    public ResponseEntity<ApiResponse<CalendarRematerializeResultDto>> rematerialize(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug) {
        Organization org = authorize(ApiScope.CALENDAR_WRITE, idOrSlug);
        return ResponseEntity.ok(ApiResponse.ok(CalendarRematerializeResultDto.from(
                guard(() -> calendarAdminService.rematerialize(org.getId())))));
    }

    @PostMapping("/calendar/rematerialize-all")
    @AdminAction("calendar-event.rematerialize-all")
    @Operation(summary = "Rebuild every shul's calendar",
            description = "Rebuilds the materialized calendar of every shul. SYNCHRONOUS: can take tens of seconds. Super admins only, "
                    + "with a key that is not limited to specific shuls, and the calendar:write scope.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Rebuilt; the body has the window"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN (not a super admin)")
    })
    public ResponseEntity<ApiResponse<CalendarRematerializeResultDto>> rematerializeAll() {
        apiAuthorizationService.requireSuperAdmin(ApiScope.CALENDAR_WRITE);
        return ResponseEntity.ok(ApiResponse.ok(CalendarRematerializeResultDto.from(
                guard(calendarAdminService::rematerializeAll))));
    }

    private ResponseEntity<ApiResponse<CalendarImportResultDto>> importResponse(CalendarAdminService.ImportOutcome outcome) {
        if (!outcome.success()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, IMPORT_FAILED, "Calendar import failed: " + outcome.errorMessage());
        }
        return ResponseEntity.ok(ApiResponse.ok(CalendarImportResultDto.from(outcome)));
    }

    /** 401 without a token, then 404 for an unknown or disabled shul, then scope and shul access. */
    private Organization authorize(ApiScope scope, String idOrSlug) {
        apiAuthorizationService.requireScope(scope);
        Organization org = organizationService.findById(idOrSlug)
                .or(() -> organizationService.findByUrlSlug(idOrSlug))
                .filter(Organization::isEnabled)
                .orElseThrow(() -> ApiException.notFound("Organization not found: " + idOrSlug));
        apiAuthorizationService.require(scope, org.getId());
        return org;
    }

    private static Long parseEntryId(String value) {
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            throw ApiException.notFound("Entry not found");
        }
    }

    private static LocalDate parseDate(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ApiException.validation(field + " is required (YYYY-MM-DD)");
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw ApiException.validation(field + " must be an ISO date (YYYY-MM-DD)");
        }
    }

    /** Maps the service's domain exceptions onto API error codes. AccessDeniedException is mapped by the handler. */
    private static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (CalendarEntryNotFoundException e) {
            throw ApiException.notFound(e.getMessage());
        } catch (IllegalArgumentException e) {
            throw ApiException.validation(e.getMessage());
        }
    }
}
