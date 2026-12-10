package io.github.moutasemqassas.ticketstorm.inventory.web;

import java.time.Instant;
import java.util.UUID;

record ClaimHoldResponse(UUID holdId, Instant expiresAt) {
}
