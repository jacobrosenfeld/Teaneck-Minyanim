package com.tbdev.teaneckminyanim.service;

import com.tbdev.teaneckminyanim.enums.Nusach;
import com.tbdev.teaneckminyanim.minyan.MinyanType;
import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Minyan;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LocationAdminServiceTest {
    private LocationService locationService;
    private MinyanService minyanService;
    private TNMUserService userService;
    private CalendarMaterializationService materialization;
    private LocationAdminService service;
    private Location main;

    @BeforeEach
    void setUp() {
        locationService = mock(LocationService.class);
        minyanService = mock(MinyanService.class);
        userService = mock(TNMUserService.class);
        materialization = mock(CalendarMaterializationService.class);
        service = new LocationAdminService(locationService, minyanService, userService, materialization);

        main = new Location("L1", "Main Sanctuary", "ORG-A");
        Location other = new Location("L2", "Beis Medrash", "ORG-A");
        Location foreign = new Location("LB", "Foreign", "ORG-B");
        when(userService.canAccessOrganization("ORG-A")).thenReturn(true);
        when(locationService.findMatching("ORG-A")).thenReturn(List.of(main, other));
        when(locationService.findById("L1")).thenReturn(main);
        when(locationService.findById("L2")).thenReturn(other);
        when(locationService.findById("LB")).thenReturn(foreign);
        when(locationService.save(any())).thenReturn(true);
        when(locationService.update(any())).thenReturn(true);
        when(locationService.delete(any())).thenReturn(true);
        when(minyanService.findMatching("ORG-A")).thenReturn(List.of());
    }

    private static Minyan minyanAt(String id, String locationId, MinyanType type, String notes) {
        Minyan m = new Minyan();
        m.setId(id);
        m.setOrganizationId("ORG-A");
        m.setLocationId(locationId);
        m.setType(type);
        m.setNotes(notes);
        m.setNusach(Nusach.ASHKENAZ);
        return m;
    }

    @Test
    void createTrimsAndSaves() {
        Location created = service.create("ORG-A", "  Social Hall ");

        assertEquals("Social Hall", created.getName());
        assertEquals("ORG-A", created.getOrganizationId());
        verify(locationService).save(created);
    }

    @Test
    void createRejectsBlankNameDuplicateAndTooLong() {
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", "   "));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", null));
        IllegalArgumentException duplicate = assertThrows(IllegalArgumentException.class,
                () -> service.create("ORG-A", "main SANCTUARY"));
        assertTrue(duplicate.getMessage().contains("already has a location"));
        assertThrows(IllegalArgumentException.class, () -> service.create("ORG-A", "x".repeat(256)));
        verify(locationService, never()).save(any());
    }

    @Test
    void createFailsLoudlyWhenSaveFails() {
        when(locationService.save(any())).thenReturn(false);

        assertThrows(IllegalStateException.class, () -> service.create("ORG-A", "New"));
    }

    @Test
    void updateRenamesAndSyncsTheCalendar() {
        Location updated = service.update("ORG-A", "L1", "Main Hall");

        assertEquals("Main Hall", updated.getName());
        verify(locationService).update(main);
        verify(materialization).syncRulesForOrganizationLive("ORG-A");
    }

    @Test
    void updateMayKeepItsOwnNameWithDifferentCaseButNotTakeAnothers() {
        assertEquals("MAIN SANCTUARY", service.update("ORG-A", "L1", "MAIN SANCTUARY").getName());
        assertThrows(IllegalArgumentException.class, () -> service.update("ORG-A", "L1", "beis medrash"));
    }

    @Test
    void updateFailsLoudlyWhenSaveFailsAndDoesNotSync() {
        when(locationService.update(any())).thenReturn(false);

        assertThrows(IllegalStateException.class, () -> service.update("ORG-A", "L1", "Renamed"));
        verify(materialization, never()).syncRulesForOrganizationLive(any());
    }

    @Test
    void unknownLocationOrAnotherShulsLocationIsNotFound() {
        assertThrows(LocationAdminService.LocationNotFoundException.class, () -> service.update("ORG-A", "nope", "X"));
        assertThrows(LocationAdminService.LocationNotFoundException.class, () -> service.update("ORG-A", "LB", "X"));
        assertThrows(LocationAdminService.LocationNotFoundException.class, () -> service.delete("ORG-A", "LB"));
        verify(locationService, never()).delete(any());
    }

    @Test
    void deleteUnusedLocationDeletes() {
        when(minyanService.findMatching("ORG-A")).thenReturn(List.of(minyanAt("M1", "L2", MinyanType.MINCHA, null)));

        Location deleted = service.delete("ORG-A", "L1");

        assertEquals("L1", deleted.getId());
        verify(locationService).delete(main);
    }

    @Test
    void deleteInUseLocationListsTheMinyanim() {
        when(minyanService.findMatching("ORG-A")).thenReturn(List.of(
                minyanAt("M1", "L1", MinyanType.SHACHARIS, "Early"),
                minyanAt("M2", "L2", MinyanType.MINCHA, null),
                minyanAt("M3", "L1", MinyanType.MAARIV, null)));

        LocationInUseException e = assertThrows(LocationInUseException.class, () -> service.delete("ORG-A", "L1"));

        assertEquals(2, e.getMinyanim().size());
        assertEquals("M1", e.getMinyanim().get(0).id());
        assertEquals("SHACHARIS", e.getMinyanim().get(0).type());
        assertTrue(e.getMinyanim().get(0).display().contains("Early"));
        assertEquals("M3", e.getMinyanim().get(1).id());
        assertTrue(e.getMessage().contains("used by 2 minyanim"));
        verify(locationService, never()).delete(any());
    }

    @Test
    void deleteFailsLoudlyWhenDeleteFails() {
        when(locationService.delete(any())).thenReturn(false);

        assertThrows(IllegalStateException.class, () -> service.delete("ORG-A", "L1"));
    }

    @Test
    void anotherShulIsDeniedBeforeAnythingElse() {
        when(userService.canAccessOrganization("ORG-B")).thenReturn(false);

        assertThrows(AccessDeniedException.class, () -> service.list("ORG-B"));
        assertThrows(AccessDeniedException.class, () -> service.create("ORG-B", "X"));
        assertThrows(AccessDeniedException.class, () -> service.update("ORG-B", "LB", "X"));
        assertThrows(AccessDeniedException.class, () -> service.delete("ORG-B", "LB"));
        verifyNoInteractions(materialization);
        verify(locationService, never()).save(any());
        verify(locationService, never()).delete(any());
    }
}
