package com.tbdev.teaneckminyanim.service;

import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Minyan;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin actions on a shul's locations, shared by the admin panel and the admin API. Each method checks that the
 * caller can access the shul, validates, saves, and (when names are shown elsewhere) syncs the calendar.
 *
 * <p>Errors: {@link AccessDeniedException}, {@link LocationNotFoundException}, {@link LocationInUseException}
 * and {@link IllegalArgumentException} (invalid input, with a message safe to show).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LocationAdminService {
    static final int MAX_NAME_LENGTH = 255;

    private final LocationService locationService;
    private final MinyanService minyanService;
    private final TNMUserService userService;
    private final CalendarMaterializationService calendarMaterializationService;

    /** The location does not exist, or it belongs to a different shul. */
    public static class LocationNotFoundException extends RuntimeException {
        public LocationNotFoundException(String message) {
            super(message);
        }
    }

    @Transactional(readOnly = true)
    public List<Location> list(String orgId) {
        requireAccess(orgId);
        return locationService.findMatching(orgId);
    }

    /** Number of the shul's minyanim at each location id. */
    @Transactional(readOnly = true)
    public Map<String, Long> minyanCounts(String orgId) {
        requireAccess(orgId);
        Map<String, Long> counts = new HashMap<>();
        for (Minyan minyan : minyanService.findMatching(orgId)) {
            counts.merge(String.valueOf(minyan.getLocationId()), 1L, Long::sum);
        }
        return counts;
    }

    @Transactional
    public Location create(String orgId, String name) {
        requireAccess(orgId);
        String cleaned = validateName(orgId, null, name);
        Location location = new Location(cleaned, orgId);
        if (!locationService.save(location)) {
            throw new IllegalStateException("The location could not be saved.");
        }
        return location;
    }

    /** Renames a location and refreshes the materialized calendar so location names stay current. */
    @Transactional
    public Location update(String orgId, String locationId, String name) {
        requireAccess(orgId);
        Location location = requireLocation(orgId, locationId);
        String cleaned = validateName(orgId, locationId, name);
        location.setName(cleaned);
        if (!locationService.update(location)) {
            throw new IllegalStateException("The location could not be saved.");
        }
        calendarMaterializationService.syncRulesForOrganizationLive(orgId);
        return location;
    }

    /** Deletes an unused location. @throws LocationInUseException when a minyan of the shul still uses it */
    @Transactional
    public Location delete(String orgId, String locationId) {
        requireAccess(orgId);
        Location location = requireLocation(orgId, locationId);
        List<LocationInUseException.InUseMinyan> using = minyanService.findMatching(orgId).stream()
                .filter(m -> locationId.equals(m.getLocationId()))
                .map(m -> new LocationInUseException.InUseMinyan(m.getId(),
                        m.getType() == null ? null : m.getType().name(), display(m)))
                .toList();
        if (!using.isEmpty()) {
            throw new LocationInUseException(using);
        }
        if (!locationService.delete(location)) {
            throw new IllegalStateException("The location could not be deleted.");
        }
        return location;
    }

    private static String display(Minyan minyan) {
        String type = minyan.getType() == null ? "Minyan" : minyan.getType().displayName();
        String notes = minyan.getNotes();
        return notes == null || notes.isBlank() ? type : type + " (" + notes.trim() + ")";
    }

    private String validateName(String orgId, String ignoreLocationId, String name) {
        String cleaned = name == null ? "" : name.trim();
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("A location name is required.");
        }
        if (cleaned.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("A location name can be at most " + MAX_NAME_LENGTH + " characters.");
        }
        boolean duplicate = locationService.findMatching(orgId).stream()
                .filter(l -> ignoreLocationId == null || !ignoreLocationId.equals(l.getId()))
                .anyMatch(l -> l.getName() != null && l.getName().trim().equalsIgnoreCase(cleaned));
        if (duplicate) {
            throw new IllegalArgumentException("This shul already has a location named '" + cleaned + "'.");
        }
        return cleaned;
    }

    private void requireAccess(String orgId) {
        if (orgId == null || !userService.canAccessOrganization(orgId)) {
            throw new AccessDeniedException("You do not have permission to access this shul.");
        }
    }

    private Location requireLocation(String orgId, String locationId) {
        Location location = locationId == null ? null : locationService.findById(locationId);
        if (location == null || !orgId.equals(location.getOrganizationId())) {
            throw new LocationNotFoundException("Location not found.");
        }
        return location;
    }
}
