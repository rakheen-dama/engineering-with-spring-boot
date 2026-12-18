package com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox.Notifications.Page;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.InvalidInput;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.Refused.Code;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A person's own notifications. The gateway says who is asking; nothing here takes a user id from anywhere else. */
@RestController
@RequestMapping("/api/notifications")
class NotificationsController {

    private final Notifications notifications;

    NotificationsController(Notifications notifications) {
        this.notifications = notifications;
    }

    @Operation(summary = "What the caller was told, newest first by when it happened")
    @GetMapping
    Page list(@Parameter(hidden = true) @RequestHeader(name = "X-User-Id", required = false) String userId,
              @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
              @RequestParam(required = false) String cursor) {
        return notifications.page(person(userId), limit, cursor == null || cursor.isEmpty() ? null : Cursor.parse(cursor));
    }

    @Operation(summary = "Mark everything stored until now as read")
    @PostMapping("/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@Parameter(hidden = true) @RequestHeader(name = "X-User-Id", required = false) String userId) {
        notifications.markRead(person(userId));
    }

    private static String person(String userId) {
        if ("operator".equals(userId)) {
            throw new Refused(Code.WRONG_ROLE, "the operator has no notifications");
        }
        if (userId == null || !userId.matches("usr_[0-9A-Za-z]{24}")) {
            throw new InvalidInput("X-User-Id", "must name the person the request is for");
        }
        return userId;
    }
}
