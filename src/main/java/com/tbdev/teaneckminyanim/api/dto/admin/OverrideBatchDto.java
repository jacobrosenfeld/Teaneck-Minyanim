package com.tbdev.teaneckminyanim.api.dto.admin;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** The overrides written by a batch (or, for a dry run, the ones that would be written, without ids). */
@Schema(description = "Overrides written by a batch, in row order, one per day")
public record OverrideBatchDto(List<OverrideDto> rows) {
}
