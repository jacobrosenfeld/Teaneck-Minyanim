package com.tbdev.teaneckminyanim.service;

import com.tbdev.teaneckminyanim.enums.Role;
import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Organization;
import com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry;
import com.tbdev.teaneckminyanim.model.TNMUser;
import com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository;
import com.tbdev.teaneckminyanim.service.calendar.CalendarImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CalendarAdminServiceTest {
    private TNMUserService userService;
    private OrganizationService organizationService;
    private LocationService locationService;
    private OrganizationCalendarEntryRepository entries;
    private CalendarMaterializationService materialization;
    private CalendarMaterializationScheduler scheduler;
    private CalendarImportService importService;
    private CalendarAdminService service;
    private OrganizationCalendarEntry entry;
    private Organization org;

    @BeforeEach
    void setUp() {
        userService = mock(TNMUserService.class);
        organizationService = mock(OrganizationService.class);
        locationService = mock(LocationService.class);
        entries = mock(OrganizationCalendarEntryRepository.class);
        materialization = mock(CalendarMaterializationService.class);
        scheduler = mock(CalendarMaterializationScheduler.class);
        importService = mock(CalendarImportService.class);
        service = new CalendarAdminService(userService, organizationService, locationService, entries,
                materialization, scheduler, importService);

        entry = OrganizationCalendarEntry.builder().id(7L).organizationId("ORG-A").title("Mincha")
                .date(LocalDate.of(2026, 12, 14)).enabled(true).build();
        org = new Organization();
        org.setId("ORG-A");
        org.setCalendar("https://example.com/cal.csv");

        when(userService.canAccessOrganization("ORG-A")).thenReturn(true);
        when(userService.getCurrentUser()).thenReturn(user(Role.ADMIN));
        when(entries.findById(7L)).thenReturn(Optional.of(entry));
        when(entries.save(any())).thenAnswer(i -> i.getArgument(0));
        when(organizationService.findById("ORG-A")).thenReturn(Optional.of(org));
        when(materialization.getWindowBounds()).thenReturn(
                new CalendarMaterializationService.WindowBounds(LocalDate.of(2026, 11, 11), LocalDate.of(2027, 1, 27)));
        when(locationService.findById("LOC-A")).thenReturn(new Location("LOC-A", "Main", "ORG-A"));
        when(locationService.findById("LOC-B")).thenReturn(new Location("LOC-B", "Other", "ORG-B"));
    }

    private static TNMUser user(Role role) {
        return TNMUser.builder().username("u").roleId(role.getId()).organizationId("ORG-A").enabled(true).build();
    }

    private static CalendarImportService.ImportResult success() {
        CalendarImportService.ImportResult result = new CalendarImportService.ImportResult();
        result.success = true;
        result.totalParsed = 10;
        result.newEntries = 4;
        result.updatedEntries = 5;
        result.duplicatesSkipped = 1;
        result.disabledMissingEntries = 2;
        return result;
    }

    // --- enable / disable ---------------------------------------------------------------------------------

    @Test
    void disableMarksManualChoiceAndSyncs() {
        service.setEntryEnabled("ORG-A", 7L, false, "u");

        assertFalse(entry.isEnabled());
        assertTrue(entry.isEnabledManuallySet());
        verify(entries).save(entry);
        verify(materialization).syncImportedEntryLive(entry);
    }

    @Test
    void enableIsIdempotentAndRestoresSourceDeletedEntry() {
        entry.setEnabled(false);
        entry.setSourceDeleted(true);

        service.setEntryEnabled("ORG-A", 7L, true, "u");
        service.setEntryEnabled("ORG-A", 7L, true, "u");

        assertTrue(entry.isEnabled());
        assertTrue(entry.isEnabledManuallySet());
        assertEquals(OrganizationCalendarEntry.SOURCE_RESTORED_REASON, entry.getDuplicateReason());
        verify(materialization, times(2)).syncImportedEntryLive(entry);
    }

    @Test
    void enableOfLiveEntryDoesNotTouchDuplicateReason() {
        service.setEntryEnabled("ORG-A", 7L, true, "u");
        assertNull(entry.getDuplicateReason());
    }

    @Test
    void entryOfAnotherShulOrMissingIsNotFound() {
        entry.setOrganizationId("ORG-B");
        assertThrows(CalendarEntryNotFoundException.class, () -> service.setEntryEnabled("ORG-A", 7L, false, "u"));
        assertThrows(CalendarEntryNotFoundException.class, () -> service.setEntryEnabled("ORG-A", 99L, false, "u"));
        verify(materialization, never()).syncImportedEntryLive(any());
    }

    @Test
    void noShulAccessIsDenied() {
        when(userService.canAccessOrganization("ORG-A")).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> service.setEntryEnabled("ORG-A", 7L, false, "u"));
        assertThrows(AccessDeniedException.class, () -> service.setEntryLocation("ORG-A", 7L, "LOC-A", "u"));
        assertThrows(AccessDeniedException.class, () -> service.listEntries("ORG-A", LocalDate.now(), LocalDate.now()));
        assertThrows(AccessDeniedException.class, () -> service.rematerialize("ORG-A"));
        verifyNoInteractions(scheduler);
    }

    // --- location -------------------------------------------------------------------------------------------

    @Test
    void locationSetsNameAndManualEditFieldsAndSyncs() {
        service.setEntryLocation("ORG-A", 7L, "LOC-A", "alice");

        assertEquals("Main", entry.getLocation());
        assertTrue(entry.isLocationManuallyEdited());
        assertEquals("alice", entry.getManuallyEditedBy());
        assertTrue(entry.getManuallyEditedAt() != null);
        verify(materialization).syncImportedEntryLive(entry);
    }

    @Test
    void emptyLocationClearsIt() {
        entry.setLocation("Main");
        service.setEntryLocation("ORG-A", 7L, "", "alice");
        assertNull(entry.getLocation());
        assertTrue(entry.isLocationManuallyEdited());
        verify(materialization).syncImportedEntryLive(entry);
    }

    @Test
    void locationOfAnotherShulOrUnknownIsRejected() {
        IllegalArgumentException other = assertThrows(IllegalArgumentException.class,
                () -> service.setEntryLocation("ORG-A", 7L, "LOC-B", "alice"));
        assertEquals("Location not found", other.getMessage());
        assertThrows(IllegalArgumentException.class, () -> service.setEntryLocation("ORG-A", 7L, "NOPE", "alice"));
        assertFalse(entry.isLocationManuallyEdited());
        verify(entries, never()).save(any());
        verify(materialization, never()).syncImportedEntryLive(any());
    }

    // --- list -----------------------------------------------------------------------------------------------

    @Test
    void listRejectsBadRanges() {
        LocalDate d = LocalDate.of(2026, 12, 1);
        assertThrows(IllegalArgumentException.class, () -> service.listEntries("ORG-A", d, d.minusDays(1)));
        assertThrows(IllegalArgumentException.class, () -> service.listEntries("ORG-A", d, d.plusDays(62)));
        when(entries.findEntriesInRange("ORG-A", d, d.plusDays(61))).thenReturn(List.of(entry));
        assertEquals(1, service.listEntries("ORG-A", d, d.plusDays(61)).size());
    }

    // --- import ---------------------------------------------------------------------------------------------

    @Test
    void importRequiresManagerRole() {
        when(userService.getCurrentUser()).thenReturn(user(Role.USER));
        assertThrows(AccessDeniedException.class, () -> service.importNow("ORG-A"));
        assertThrows(AccessDeniedException.class, () -> service.reimportAll("ORG-A"));
        verifyNoInteractions(importService);
        verify(entries, never()).deleteAll(any());
    }

    @Test
    void importRequiresShulAccess() {
        when(userService.canAccessOrganization("ORG-A")).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> service.importNow("ORG-A"));
        verifyNoInteractions(importService);
    }

    @Test
    void managerImportReturnsCounts() {
        when(importService.importCalendarForOrganization("ORG-A")).thenReturn(success());

        CalendarAdminService.ImportOutcome outcome = service.importNow("ORG-A");

        assertTrue(outcome.success());
        assertEquals(10, outcome.totalParsed());
        assertEquals(4, outcome.newEntries());
        assertEquals(5, outcome.updatedEntries());
        assertEquals(1, outcome.duplicatesSkipped());
        assertEquals(2, outcome.disabledMissingEntries());
    }

    @Test
    void importWithoutCalendarUrlIsRejected() {
        org.setCalendar("  ");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.importNow("ORG-A"));
        assertEquals("This shul has no calendar URL configured", e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> service.reimportAll("ORG-A"));
        verifyNoInteractions(importService);
        verify(entries, never()).deleteAll(any());
    }

    @Test
    void failedImportIsReportedNotThrown() {
        CalendarImportService.ImportResult failed = new CalendarImportService.ImportResult();
        failed.success = false;
        failed.errorMessage = "HTTP 500";
        when(importService.importCalendarForOrganization("ORG-A")).thenReturn(failed);
        CalendarAdminService.ImportOutcome outcome = service.importNow("ORG-A");
        assertFalse(outcome.success());
        assertEquals("HTTP 500", outcome.errorMessage());

        when(importService.importCalendarForOrganization("ORG-A")).thenThrow(new IllegalStateException("boom"));
        outcome = service.importNow("ORG-A");
        assertFalse(outcome.success());
        assertEquals("boom", outcome.errorMessage());
    }

    @Test
    void reimportDeletesEntriesThenClearsImportedEventsThenImports() {
        List<OrganizationCalendarEntry> existing = List.of(entry);
        when(entries.findByOrganizationIdOrderByDateDesc("ORG-A")).thenReturn(existing);
        when(materialization.clearImportedEventsForOrganization("ORG-A")).thenReturn(3L);
        when(importService.importCalendarForOrganization("ORG-A")).thenReturn(success());

        CalendarAdminService.ImportOutcome outcome = service.reimportAll("ORG-A");

        InOrder order = inOrder(entries, materialization, importService);
        order.verify(entries).deleteAll(existing);
        order.verify(materialization).clearImportedEventsForOrganization("ORG-A");
        order.verify(importService).importCalendarForOrganization("ORG-A");
        assertEquals(1, outcome.deletedEntries());
        assertEquals(3, outcome.deletedMaterializedEvents());
        assertEquals(4, outcome.newEntries());
    }

    // --- rematerialize --------------------------------------------------------------------------------------

    @Test
    void rematerializeCallsSchedulerAndReportsWindow() {
        CalendarAdminService.RematerializeOutcome outcome = service.rematerialize("ORG-A");
        verify(scheduler).triggerMaterialization("ORG-A");
        assertEquals("ORG-A", outcome.organizationId());
        assertEquals(LocalDate.of(2026, 11, 11), outcome.windowStart());
        assertEquals(LocalDate.of(2027, 1, 27), outcome.windowEnd());
    }

    @Test
    void rematerializeAllIsSuperAdminOnly() {
        when(userService.isSuperAdmin()).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> service.rematerializeAll());
        verifyNoInteractions(scheduler);

        when(userService.isSuperAdmin()).thenReturn(true);
        CalendarAdminService.RematerializeOutcome outcome = service.rematerializeAll();
        verify(scheduler).triggerMaterialization();
        assertNull(outcome.organizationId());
    }
}
