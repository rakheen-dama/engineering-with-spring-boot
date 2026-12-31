package com.engineeringwithspringboot.showcase.uber.location.drivers;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

record OffDuty(@NotNull(message = "is required") UUID session) {
}
