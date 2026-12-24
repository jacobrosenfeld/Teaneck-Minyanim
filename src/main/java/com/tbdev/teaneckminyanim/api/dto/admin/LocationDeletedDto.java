package com.tbdev.teaneckminyanim.api.dto.admin;

import io.swagger.v3.oas.annotations.media.Schema;

/** Result of deleting a location or a minyan. */
@Schema(description = "Confirmation that a location or minyan was deleted")
public record LocationDeletedDto(boolean deleted, String id) {
}
