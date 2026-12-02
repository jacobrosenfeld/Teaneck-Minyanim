package com.tbdev.teaneckminyanim.api.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.tbdev.teaneckminyanim.api.ApiException;
import com.tbdev.teaneckminyanim.api.OpenApiConfig;
import com.tbdev.teaneckminyanim.api.dto.ApiResponse;
import com.tbdev.teaneckminyanim.api.dto.admin.LocationDeletedDto;
import com.tbdev.teaneckminyanim.api.dto.admin.LocationDto;
import com.tbdev.teaneckminyanim.api.dto.admin.LocationRequest;
import com.tbdev.teaneckminyanim.enums.ApiScope;
import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Organization;
import com.tbdev.teaneckminyanim.security.AdminAction;
import com.tbdev.teaneckminyanim.service.LocationAdminService;
import com.tbdev.teaneckminyanim.service.LocationInUseException;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Admin API for a shul's locations.
 *
 * <pre>
 * GET    /api/v1/organizations/{idOrSlug}/locations                 list (schedule:read)
 * POST   /api/v1/organizations/{idOrSlug}/locations                 create (shul:write)
 * PATCH  /api/v1/organizations/{idOrSlug}/locations/{locationId}    rename (shul:write)
 * DELETE /api/v1/organizations/{idOrSlug}/locations/{locationId}    delete; 409 LOCATION_IN_USE while minyanim use it (shul:write)
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/organizations/{idOrSlug}/locations")
@RequiredArgsConstructor
@Tag(name = "Admin: Locations", description = "Manage a shul's locations. Requires a bearer token (API key or app token).")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class LocationAdminApiController {
    public static final String LOCATION_IN_USE = "LOCATION_IN_USE";

    private final OrganizationService organizationService;
    private final LocationAdminService locationAdminService;
    private final ApiAuthorizationService apiAuthorizationService;

    @GetMapping
    @Operation(summary = "List a shul's locations",
            description = "Every location of the shul with the number of minyanim held there. "
                    + "Requires the schedule:read scope and access to the shul.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The locations"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown or disabled shul")
    })
    public ResponseEntity<ApiResponse<List<LocationDto>>> list(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug) {
        Organization org = authorize(ApiScope.SCHEDULE_READ, idOrSlug);
        Map<String, Long> counts = locationAdminService.minyanCounts(org.getId());
        List<LocationDto> data = locationAdminService.list(org.getId()).stream()
                .map(l -> LocationDto.from(l, counts.getOrDefault(l.getId(), 0L)))
                .toList();
        return ResponseEntity.ok(ApiResponse.ok(data, Map.of("count", data.size())));
    }

    @PostMapping
    @AdminAction("location.create")
    @Operation(summary = "Create a location",
            description = "The name is required, trimmed, at most 255 characters, and must not match another location of the "
                    + "shul (case-insensitive). Requires the shul:write scope.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "The new location"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "VALIDATION_ERROR: blank, too long or duplicate name"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown or disabled shul")
    })
    public ResponseEntity<ApiResponse<LocationDto>> create(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(schema = @Schema(implementation = LocationRequest.class)))
            @RequestBody JsonNode rawBody) {
        Organization org = authorize(ApiScope.SHUL_WRITE, idOrSlug);
        LocationRequest body = StrictJsonBody.read(rawBody, LocationRequest.class);
        Location created = translate(() -> locationAdminService.create(org.getId(), body.name()));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(LocationDto.from(created, 0)));
    }

    @PatchMapping("/{locationId}")
    @AdminAction("location.update")
    @Operation(summary = "Rename a location",
            description = "Same name rules as create. The public schedule shows the new name immediately. Requires the shul:write scope.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The renamed location"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "VALIDATION_ERROR: blank, too long or duplicate name"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown shul, or no such location in this shul")
    })
    public ResponseEntity<ApiResponse<LocationDto>> update(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug,
            @Parameter(description = "Location ID") @PathVariable String locationId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(schema = @Schema(implementation = LocationRequest.class)))
            @RequestBody JsonNode rawBody) {
        Organization org = authorize(ApiScope.SHUL_WRITE, idOrSlug);
        LocationRequest body = StrictJsonBody.read(rawBody, LocationRequest.class);
        Location updated = translate(() -> locationAdminService.update(org.getId(), locationId, body.name()));
        long count = locationAdminService.minyanCounts(org.getId()).getOrDefault(updated.getId(), 0L);
        return ResponseEntity.ok(ApiResponse.ok(LocationDto.from(updated, count)));
    }

    @DeleteMapping("/{locationId}")
    @AdminAction("location.delete")
    @Operation(summary = "Delete a location",
            description = "Fails with 409 LOCATION_IN_USE while any minyan of the shul is held at the location; `meta.minyanim` "
                    + "lists them as {id, type, display}. Move or delete those minyanim first. Requires the shul:write scope.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Deleted: {deleted:true, id}"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHENTICATED or INVALID_TOKEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "INSUFFICIENT_SCOPE or FORBIDDEN"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "NOT_FOUND: unknown shul, or no such location in this shul"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "LOCATION_IN_USE: minyanim still use it (listed in meta.minyanim)")
    })
    public ResponseEntity<ApiResponse<LocationDeletedDto>> delete(
            @Parameter(description = "Shul ID or slug", example = "bmob") @PathVariable String idOrSlug,
            @Parameter(description = "Location ID") @PathVariable String locationId) {
        Organization org = authorize(ApiScope.SHUL_WRITE, idOrSlug);
        try {
            Location deleted = translate(() -> locationAdminService.delete(org.getId(), locationId));
            return ResponseEntity.ok(ApiResponse.ok(new LocationDeletedDto(true, deleted.getId())));
        } catch (LocationInUseException e) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("minyanim", e.getMinyanim());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiResponse<>(null, meta,
                    new ApiResponse.ApiError(LOCATION_IN_USE, e.getMessage())));
        }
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

    private static <T> T translate(Supplier<T> action) {
        try {
            return action.get();
        } catch (LocationAdminService.LocationNotFoundException e) {
            throw ApiException.notFound(e.getMessage());
        } catch (IllegalArgumentException e) {
            throw ApiException.validation(e.getMessage());
        } catch (IllegalStateException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, ApiException.INTERNAL_ERROR, e.getMessage());
        }
    }
}
