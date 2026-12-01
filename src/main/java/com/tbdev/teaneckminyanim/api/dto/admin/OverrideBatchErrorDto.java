package com.tbdev.teaneckminyanim.api.dto.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/** One invalid row in a rejected batch. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "A problem with one batch row")
public record OverrideBatchErrorDto(
        @Schema(description = "1-based position of the row in the request", example = "3") long row,
        @Schema(description = "The request field at fault, when known", example = "startTime") String field,
        @Schema(example = "Start time must be 24-hour HH:mm") String message) {
}
