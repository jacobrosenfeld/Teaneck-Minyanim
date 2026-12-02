package com.tbdev.teaneckminyanim.service;

import com.tbdev.teaneckminyanim.enums.Nusach;
import com.tbdev.teaneckminyanim.minyan.MinyanDay;
import com.tbdev.teaneckminyanim.minyan.MinyanTime;
import com.tbdev.teaneckminyanim.minyan.MinyanType;
import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Minyan;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MinyanAdminServiceTest {
    private MinyanService minyanService;
    private LocationService locationService;
    private TNMUserService userService;
    private CalendarMaterializationService materialization;
    private OrganizationService organizationService;
    private MinyanAdminService service;
    private Minyan minyan;

    @BeforeEach
    void setUp() {
        minyanService = mock(MinyanService.class);
        locationService = mock(LocationService.class);
        userService = mock(TNMUserService.class);
        materialization = mock(CalendarMaterializationService.class);
        organizationService = mock(OrganizationService.class);
        service = new MinyanAdminService(minyanService, locationService, userService, materialization, organizationService);

        minyan = new Minyan("M1", MinyanType.SHACHARIS, "LOC-A", "ORG-A", true,
                "T7:0:0:0", "T7:0:0:0", "T7:0:0:0", "T7:0:0:0", "T7:0:0:0", "T7:0:0:0", "T8:30:0:0",
                "NM", "NM", "NM", "NM", "old notes", Nusach.ASHKENAZ, "#000000", "old-wa");
        when(userService.canAccessOrganization("ORG-A")).thenReturn(true);
        when(minyanService.findById("M1")).thenReturn(minyan);
        when(minyanService.update(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(locationService.findById("LOC-A")).thenReturn(new Location("LOC-A", "Main", "ORG-A"));
        when(locationService.findById("LOC-A2")).thenReturn(new Location("LOC-A2", "Second", "ORG-A"));
        when(locationService.findById("LOC-B")).thenReturn(new Location("LOC-B", "Other", "ORG-B"));
    }

    private static MinyanUpdateCommand details(Map<MinyanDay, MinyanTime> slots) {
        return new MinyanUpdateCommand(null, null, null, null, null, slots);
    }

    @Test
    void disableSavesThenSyncsRules() {
        Minyan result = service.setEnabled("ORG-A", "M1", false);

        assertFalse(result.isEnabled());
        InOrder order = inOrder(minyanService, materialization);
        order.verify(minyanService).update(minyan);
        order.verify(materialization).syncRulesForOrganizationLive("ORG-A");
    }

    @Test
    void enableSavesThenSyncsRules() {
        minyan.setEnabled(false);

        Minyan result = service.setEnabled("ORG-A", "M1", true);

        assertTrue(result.isEnabled());
        verify(minyanService).update(minyan);
        verify(materialization).syncRulesForOrganizationLive("ORG-A");
    }

    @Test
    void updateWithPartialSlotsKeepsTheOthers() {
        Map<MinyanDay, MinyanTime> slots = new EnumMap<>(MinyanDay.class);
        slots.put(MinyanDay.MONDAY, new MinyanTime("RNETZ:-5"));
        slots.put(MinyanDay.FRIDAY, null);

        service.update("ORG-A", "M1", details(slots));

        assertEquals("RNETZ:-5", minyan.getStartTime2());
        assertEquals("T7:0:0:0", minyan.getStartTime1());
        assertEquals("T7:0:0:0", minyan.getStartTime6());
        assertEquals("T8:30:0:0", minyan.getStartTime7());
        assertEquals("NM", minyan.getStartTimeRC());
        assertTrue(minyan.isEnabled());
        assertEquals("old notes", minyan.getNotes());
        verify(materialization).syncRulesForOrganizationLive("ORG-A");
    }

    @Test
    void updateChangesDetailsAndBlankClearsNotesAndWhatsapp() {
        service.update("ORG-A", "M1", new MinyanUpdateCommand(MinyanType.MAARIV, "LOC-A2", Nusach.SEFARD, "", "  ", null));

        assertEquals(MinyanType.MAARIV, minyan.getType());
        assertEquals("LOC-A2", minyan.getLocationId());
        assertEquals(Nusach.SEFARD, minyan.getNusach());
        assertNull(minyan.getNotes());
        assertNull(minyan.getWhatsapp());
    }

    @Test
    void applyCombinesEnabledAndUpdateWithOneSync() {
        Map<MinyanDay, MinyanTime> slots = new EnumMap<>(MinyanDay.class);
        slots.put(MinyanDay.SUNDAY, new MinyanTime("T9:15:0:0"));

        service.apply("ORG-A", "M1", false, details(slots));

        assertFalse(minyan.isEnabled());
        assertEquals("T9:15:0:0", minyan.getStartTime1());
        verify(minyanService).update(minyan);
        verify(materialization).syncRulesForOrganizationLive("ORG-A");
    }

    @Test
    void locationOfAnotherShulIsRejectedAndNothingChanges() {
        MinyanUpdateCommand command = new MinyanUpdateCommand(MinyanType.MAARIV, "LOC-B", null, "new notes", null, null);

        assertThrows(IllegalArgumentException.class, () -> service.apply("ORG-A", "M1", false, command));

        assertEquals("LOC-A", minyan.getLocationId());
        assertEquals(MinyanType.SHACHARIS, minyan.getType());
        assertEquals("old notes", minyan.getNotes());
        assertTrue(minyan.isEnabled());
        verify(minyanService, never()).update(any());
        verify(materialization, never()).syncRulesForOrganizationLive(any());
    }

    @Test
    void unknownOrBlankLocationIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> service.update("ORG-A", "M1", new MinyanUpdateCommand(null, "NOPE", null, null, null, null)));
        assertThrows(IllegalArgumentException.class,
                () -> service.update("ORG-A", "M1", new MinyanUpdateCommand(null, " ", null, null, null, null)));
        verify(minyanService, never()).update(any());
    }

    @Test
    void overlongTextIsRejected() {
        String tooLong = "x".repeat(256);
        assertThrows(IllegalArgumentException.class,
                () -> service.update("ORG-A", "M1", new MinyanUpdateCommand(null, null, null, tooLong, null, null)));
        assertThrows(IllegalArgumentException.class,
                () -> service.update("ORG-A", "M1", new MinyanUpdateCommand(null, null, null, null, tooLong, null)));
        verify(minyanService, never()).update(any());
    }

    @Test
    void minyanOfAnotherShulIsNotFound() {
        Minyan other = new Minyan();
        other.setId("M-B");
        other.setOrganizationId("ORG-B");
        when(minyanService.findById("M-B")).thenReturn(other);

        assertThrows(MinyanAdminService.MinyanNotFoundException.class, () -> service.setEnabled("ORG-A", "M-B", false));
        verify(minyanService, never()).update(any());
        verify(materialization, never()).syncRulesForOrganizationLive(any());
    }

    @Test
    void missingMinyanIsNotFound() {
        assertThrows(MinyanAdminService.MinyanNotFoundException.class,
                () -> service.update("ORG-A", "NOPE", details(Map.of())));
    }

    @Test
    void withoutShulAccessNothingIsReadOrWritten() {
        when(userService.canAccessOrganization("ORG-B")).thenReturn(false);

        assertThrows(AccessDeniedException.class, () -> service.setEnabled("ORG-B", "M1", false));
        assertThrows(AccessDeniedException.class, () -> service.update("ORG-B", "M1", details(Map.of())));
        assertThrows(AccessDeniedException.class, () -> service.get("ORG-B", "M1"));
        assertThrows(AccessDeniedException.class, () -> service.list("ORG-B"));
        assertThrows(AccessDeniedException.class, () -> service.setEnabled(null, "M1", false));
        verifyNoInteractions(materialization);
        verify(minyanService, never()).findById(any());
        verify(minyanService, never()).update(any());
    }

    // --- create and delete -----------------------------------------------------------------------------

    private static Map<MinyanDay, MinyanTime> allSlots() {
        Map<MinyanDay, MinyanTime> slots = new EnumMap<>(MinyanDay.class);
        for (MinyanDay day : MinyanDay.values()) {
            slots.put(day, new MinyanTime());
        }
        slots.put(MinyanDay.SUNDAY, new MinyanTime("T8:0:0:0"));
        slots.put(MinyanDay.MONDAY, new MinyanTime("RNETZ:-5"));
        return slots;
    }

    private MinyanCreateCommand create(MinyanType type, String locationId, Nusach nusach, Boolean enabled,
                                       Map<MinyanDay, MinyanTime> slots) {
        return new MinyanCreateCommand(type, locationId, nusach, "  Notes ", "", enabled, slots);
    }

    private void shul(Nusach nusach) {
        when(organizationService.findById("ORG-A")).thenReturn(java.util.Optional.of(
                com.tbdev.teaneckminyanim.model.Organization.builder().id("ORG-A").name("A").orgColor("#111111").nusach(nusach).build()));
        when(minyanService.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createSavesThenSyncsRules() {
        shul(Nusach.SEFARD);

        Minyan created = service.create("ORG-A", create(MinyanType.MINCHA, "LOC-A", Nusach.ARIZAL, null, allSlots()));

        assertEquals(MinyanType.MINCHA, created.getType());
        assertEquals("LOC-A", created.getLocationId());
        assertEquals("ORG-A", created.getOrganizationId());
        assertEquals("T8:0:0:0", created.getStartTime1());
        assertEquals("RNETZ:-5", created.getStartTime2());
        assertEquals("NM", created.getStartTime7());
        assertEquals(Nusach.ARIZAL, created.getNusach());
        assertTrue(created.isEnabled());
        assertEquals("  Notes ", created.getNotes());
        assertNull(created.getWhatsapp());
        InOrder order = inOrder(minyanService, materialization);
        order.verify(minyanService).save(created);
        order.verify(materialization).syncRulesForOrganizationLive("ORG-A");
    }

    @Test
    void createWithoutNusachUsesTheShulsNusach() {
        shul(Nusach.SEFARD);

        Minyan created = service.create("ORG-A", create(MinyanType.SHACHARIS, "LOC-A", null, true, allSlots()));

        assertEquals(Nusach.SEFARD, created.getNusach());
    }

    @Test
    void createWithoutNusachAndShulNusachFallsBackToUnspecified() {
        shul(null);

        Minyan created = service.create("ORG-A", create(MinyanType.SHACHARIS, "LOC-A", null, true, allSlots()));

        assertEquals(Nusach.UNSPECIFIED, created.getNusach());
    }

    @Test
    void createCanBeDisabled() {
        shul(Nusach.ASHKENAZ);

        Minyan created = service.create("ORG-A", create(MinyanType.SHACHARIS, "LOC-A", null, false, allSlots()));

        assertFalse(created.isEnabled());
        verify(materialization).syncRulesForOrganizationLive("ORG-A");
    }

    @Test
    void createValidatesBeforeSavingAnything() {
        shul(Nusach.ASHKENAZ);
        Map<MinyanDay, MinyanTime> missingSlot = allSlots();
        missingSlot.remove(MinyanDay.CHANUKA);
        Map<MinyanDay, MinyanTime> invalidSlot = allSlots();
        invalidSlot.put(MinyanDay.FRIDAY, new MinyanTime("garbage"));

        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", create(null, "LOC-A", null, true, allSlots())));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", create(MinyanType.MINCHA, null, null, true, allSlots())));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", create(MinyanType.MINCHA, " ", null, true, allSlots())));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", create(MinyanType.MINCHA, "NOPE", null, true, allSlots())));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", create(MinyanType.MINCHA, "LOC-B", null, true, allSlots())));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", create(MinyanType.MINCHA, "LOC-A", null, true, missingSlot)));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", create(MinyanType.MINCHA, "LOC-A", null, true, null)));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A",
                new MinyanCreateCommand(MinyanType.MINCHA, "LOC-A", null, "x".repeat(256), null, true, allSlots())));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A",
                new MinyanCreateCommand(MinyanType.MINCHA, "LOC-A", null, null, "x".repeat(256), true, allSlots())));
        verify(minyanService, never()).save(any());
        verify(materialization, never()).syncRulesForOrganizationLive(any());
    }

    @Test
    void createWithoutShulAccessIsDenied() {
        when(userService.canAccessOrganization("ORG-B")).thenReturn(false);

        assertThrows(AccessDeniedException.class,
                () -> service.create("ORG-B", create(MinyanType.MINCHA, "LOC-B", null, true, allSlots())));
        verify(minyanService, never()).save(any());
    }

    @Test
    void deleteRemovesThenSyncsRules() {
        Minyan deleted = service.delete("ORG-A", "M1");

        assertEquals("M1", deleted.getId());
        InOrder order = inOrder(minyanService, materialization);
        order.verify(minyanService).delete(minyan);
        order.verify(materialization).syncRulesForOrganizationLive("ORG-A");
    }

    @Test
    void deleteOfAnotherShulsOrMissingMinyanIsNotFound() {
        Minyan other = new Minyan();
        other.setId("M-B");
        other.setOrganizationId("ORG-B");
        when(minyanService.findById("M-B")).thenReturn(other);

        assertThrows(MinyanAdminService.MinyanNotFoundException.class, () -> service.delete("ORG-A", "M-B"));
        assertThrows(MinyanAdminService.MinyanNotFoundException.class, () -> service.delete("ORG-A", "NOPE"));
        verify(minyanService, never()).delete(any());
        verify(materialization, never()).syncRulesForOrganizationLive(any());
    }

    @Test
    void deleteWithoutShulAccessIsDenied() {
        when(userService.canAccessOrganization("ORG-B")).thenReturn(false);

        assertThrows(AccessDeniedException.class, () -> service.delete("ORG-B", "M1"));
        verify(minyanService, never()).delete(any());
    }
}
