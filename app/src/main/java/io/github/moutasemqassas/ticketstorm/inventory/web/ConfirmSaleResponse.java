package io.github.moutasemqassas.ticketstorm.inventory.web;

import java.util.List;
import java.util.UUID;

record ConfirmSaleResponse(UUID orderId, List<UUID> allocationIds) {}
