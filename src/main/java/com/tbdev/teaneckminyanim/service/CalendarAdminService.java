package com.tbdev.teaneckminyanim.service;

import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Organization;
import com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry;
import com.tbdev.teaneckminyanim.model.TNMUser;
import com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository;
import com.tbdev.teaneckminyanim.service.calendar.CalendarImportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Admin actions on the imported calendar, shared by the admin panel and the admin API. Each public method
 * checks the caller's access itself.
 *
 * <p>Errors: {@link AccessDeniedException} (no access to the shul, or the role may not do this),
 * {@link CalendarEntryNotFoundException} (no such entry in that shul) and {@link IllegalArgumentException}
 * (invalid input or state, with a message safe to show).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CalendarAdminService {
    public static final int MAX_RANGE_DAYS = 62;

    private final TNMUserService userService;
    private final OrganizationService organizationService;
    private final LocationService locationService;
    private final OrganizationCalendarEntryRepository entryRepository;
    private final CalendarMaterializationService materializationService;
    private final CalendarMaterializationScheduler materializationScheduler;
    private final CalendarImportService importService;

    /** Outcome of an import. {@code success=false} carries {@code errorMessage}; the counts are then zero. */
    public record ImportOutcome(boolean success, String errorMessage, int totalParsed, int newEntries,
                                int updatedEntries, int duplicatesSkipped, int disabledMissingEntries,
                                long deletedEntries, long deletedMaterializedEvents) {
    }

    /** What a rematerialization covered. {@code organizationId} is null for the all-shuls run. */
    public record RematerializeOutcome(String organizationId, LocalDate windowStart, LocalDate windowEnd) {
    }

    /** All entries of the shul in an inclusive date range of at most {@value #MAX_RANGE_DAYS} days, disabled ones too. */
    @Transactional(readOnly = true)
    public List<OrganizationCalendarEntry> listEntries(String orgId, LocalDate start, LocalDate end) {
        requireAccess(orgId);
        if (start == null || end == null) {
            throw new IllegalArgumentException("start and end dates are required");
        }
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("end cannot be before start");
        }
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_RANGE_DAYS) {
            throw new IllegalArgumentException("A date range can span at most " + MAX_RANGE_DAYS + " days");
        }
        return entryRepository.findEntriesInRange(orgId, start, end);
    }

    /**
     * Sets an entry enabled or disabled (the same effect as the panel's toggle, but absolute). The choice is
     * remembered so a later import keeps it; enabling an entry the source calendar dropped restores it.
     */
    @Transactional
    public OrganizationCalendarEntry setEntryEnabled(String orgId, Long entryId, boolean enabled, String editedBy) {
        requireAccess(orgId);
        OrganizationCalendarEntry entry = requireEntry(orgId, entryId);
        entry.setEnabled(enabled);
        entry.setEnabledManuallySet(true);
        if (enabled && entry.isSourceDeleted()) {
            entry.setDuplicateReason(OrganizationCalendarEntry.SOURCE_RESTORED_REASON);
        }
        entryRepository.save(entry);
        materializationService.syncImportedEntryLive(entry);
        return entry;
    }

    /** Flips an entry's enabled state (the admin panel's toggle button). */
    @Transactional
    public OrganizationCalendarEntry toggleEntry(String orgId, Long entryId, String editedBy) {
        requireAccess(orgId);
        OrganizationCalendarEntry entry = requireEntry(orgId, entryId);
        return setEntryEnabled(orgId, entryId, !entry.isEnabled(), editedBy);
    }

    /**
     * Sets an entry's location to one of the shul's locations, or clears it when {@code locationId} is null or
     * blank. Marks the location as manually edited so imports leave it alone.
     */
    @Transactional
    public OrganizationCalendarEntry setEntryLocation(String orgId, Long entryId, String locationId, String editedBy) {
        requireAccess(orgId);
        OrganizationCalendarEntry entry = requireEntry(orgId, entryId);
        if (locationId != null && !locationId.isBlank()) {
            Location location = locationService.findById(locationId.trim());
            if (location == null || !orgId.equals(location.getOrganizationId())) {
                throw new IllegalArgumentException("Location not found");
            }
            entry.setLocation(location.getName());
        } else {
            entry.setLocation(null);
        }
        entry.setLocationManuallyEdited(true);
        entry.setManuallyEditedBy(editedBy);
        entry.setManuallyEditedAt(LocalDateTime.now());
        entryRepository.save(entry);
        materializationService.syncImportedEntryLive(entry);
        return entry;
    }

    /**
     * Imports the shul's calendar now. Synchronous: it fetches the remote calendar (30 second timeout) and
     * can take a while. A failed fetch is returned as {@code success=false}, not thrown.
     */
    public ImportOutcome importNow(String orgId) {
        requireManager(orgId);
        requireCalendarUrl(orgId);
        return runImport(orgId, 0, 0);
    }

    /**
     * Deletes every imported entry of the shul and its materialized imported events, then imports afresh,
     * overriding manual edits. Not transactional: if the fetch then fails the shul is left without imported entries.
     */
    public ImportOutcome reimportAll(String orgId) {
        requireManager(orgId);
        requireCalendarUrl(orgId);
        List<OrganizationCalendarEntry> existing = entryRepository.findByOrganizationIdOrderByDateDesc(orgId);
        entryRepository.deleteAll(existing);
        long deletedMaterialized = materializationService.clearImportedEventsForOrganization(orgId);
        log.info("Deleted {} existing entries and {} imported materialized rows for organization {}",
                existing.size(), deletedMaterialized, orgId);
        return runImport(orgId, existing.size(), deletedMaterialized);
    }

    /** Rebuilds the shul's materialized calendar (rules events) now. Synchronous. */
    public RematerializeOutcome rematerialize(String orgId) {
        requireAccess(orgId);
        materializationScheduler.triggerMaterialization(orgId);
        CalendarMaterializationService.WindowBounds window = materializationService.getWindowBounds();
        return new RematerializeOutcome(orgId, window.getStartDate(), window.getEndDate());
    }

    /** Rebuilds the materialized calendar of every shul. Super admins only. Synchronous; can take a while. */
    public RematerializeOutcome rematerializeAll() {
        if (!userService.isSuperAdmin()) {
            throw new AccessDeniedException("Only super admins can rematerialize all calendar events");
        }
        materializationScheduler.triggerMaterialization();
        CalendarMaterializationService.WindowBounds window = materializationService.getWindowBounds();
        return new RematerializeOutcome(null, window.getStartDate(), window.getEndDate());
    }

    private ImportOutcome runImport(String orgId, long deletedEntries, long deletedMaterialized) {
        CalendarImportService.ImportResult result;
        try {
            result = importService.importCalendarForOrganization(orgId);
        } catch (RuntimeException e) {
            log.error("Calendar import failed for organization {}: {}", orgId, e.getMessage(), e);
            String message = e.getMessage() == null || e.getMessage().isBlank() ? "Unexpected error" : e.getMessage();
            return new ImportOutcome(false, message, 0, 0, 0, 0, 0, deletedEntries, deletedMaterialized);
        }
        if (result == null || !result.success) {
            String message = result == null || result.errorMessage == null || result.errorMessage.isBlank()
                    ? "Unknown error" : result.errorMessage;
            return new ImportOutcome(false, message, 0, 0, 0, 0, 0, deletedEntries, deletedMaterialized);
        }
        return new ImportOutcome(true, null, result.totalParsed, result.newEntries, result.updatedEntries,
                result.duplicatesSkipped, result.disabledMissingEntries, deletedEntries, deletedMaterialized);
    }

    private void requireAccess(String orgId) {
        if (orgId == null || !userService.canAccessOrganization(orgId)) {
            throw new AccessDeniedException("You do not have permission to access this shul.");
        }
    }

    /** Importing needs shul access and the Manager role (or a super admin); a plain user may not. */
    private void requireManager(String orgId) {
        requireAccess(orgId);
        TNMUser user = userService.getCurrentUser();
        if (user == null || !user.isAdmin()) {
            throw new AccessDeniedException("Only a shul manager or super admin can import the calendar.");
        }
    }

    private void requireCalendarUrl(String orgId) {
        Organization org = organizationService.findById(orgId)
                .orElseThrow(() -> new IllegalArgumentException("Shul not found"));
        if (org.getCalendar() == null || org.getCalendar().isBlank()) {
            throw new IllegalArgumentException("This shul has no calendar URL configured");
        }
    }

    private OrganizationCalendarEntry requireEntry(String orgId, Long entryId) {
        OrganizationCalendarEntry entry = entryId == null ? null : entryRepository.findById(entryId).orElse(null);
        if (entry == null || !orgId.equals(entry.getOrganizationId())) {
            throw new CalendarEntryNotFoundException("Entry not found");
        }
        return entry;
    }
}
