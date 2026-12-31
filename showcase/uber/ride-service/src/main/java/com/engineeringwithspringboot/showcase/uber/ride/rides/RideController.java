package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.people.Person;
import com.engineeringwithspringboot.showcase.uber.ride.rides.CarPositions.Position;
import com.engineeringwithspringboot.showcase.uber.ride.support.InvalidInput;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller.Who;
import com.engineeringwithspringboot.showcase.uber.ride.web.MayAnswer;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/rides")
class RideController {

    record RideRequest(@NotNull(message = "is required") UUID fareId) {
    }

    enum Seen { MATCHING, MATCHED }

    record Cancellation(@JsonProperty("while") @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
            description = "what the caller saw when they pressed the button") Seen seen) {
    }

    record Trips(List<Ride> items, @Schema(description = "null on the last page") String nextCursor) {
    }

    record Current(Ride ride, Instant serverTime) {
    }

    record CarNow(@Schema(description = "null: nothing has been heard of the car") Position position, Instant serverTime) {
    }

    private final Requests requests;
    private final Steps steps;
    private final RideViews views;
    private final CarPositions cars;

    RideController(Requests requests, Steps steps, RideViews views, CarPositions cars) {
        this.requests = requests;
        this.steps = steps;
        this.views = views;
        this.cars = cars;
    }

    @Operation(operationId = "requestRide", summary = "Request the ride of a fare", description = "A fare buys one ride: the same "
            + "fare again is 200 with that ride. 404: no such fare, or not yours. 409 `fare-expired`; 409 `ride-active` with the "
            + "`rideId` of the ride that is under way.")
    @ApiResponse(responseCode = "201", description = "The new ride", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "200", description = "The ride that this fare has bought", useReturnTypeSchema = true)
    @MayAnswer({Code.RIDERS_ONLY, Code.NOT_FOUND, Code.FARE_EXPIRED, Code.RIDE_ACTIVE})
    @PostMapping
    ResponseEntity<RidePage> request(@Caller(Who.RIDER) Person me, @Valid @RequestBody RideRequest request) {
        var requested = requests.request(me.id(), request.fareId());
        return ResponseEntity.status(requested.created() ? HttpStatus.CREATED : HttpStatus.OK).body(requested.ride());
    }

    @Operation(operationId = "trips", summary = "The caller's rides that are over, the latest request first",
            description = "A rider's: COMPLETED, CANCELLED, NO_DRIVERS. A driver's: those they were matched with.")
    @MayAnswer(Code.INVALID_REQUEST)
    @GetMapping
    Trips trips(@Caller Person me,
                @RequestParam(defaultValue = "20") @Min(value = 1, message = "must be from 1 to 50")
                @Max(value = 50, message = "must be from 1 to 50") int limit,
                @Parameter(description = "nextCursor of the page before; its content means nothing to the caller")
                @RequestParam(required = false) @Size(max = 200, message = "is too long") String cursor) {
        var found = views.over(me.id(), me.drives(), Cursor.read(cursor), limit + 1);
        var page = found.subList(0, Math.min(limit, found.size()));
        return new Trips(page, found.size() > limit ? Cursor.after(page.getLast()) : null);
    }

    @Operation(operationId = "currentRide", summary = "The caller's ride that is under way, if there is one")
    @MayAnswer(Code.RIDERS_ONLY)
    @GetMapping("/current")
    Current current(@Caller(Who.RIDER) Person me) {
        return new Current(views.underWay(me.id()).orElse(null), views.now());
    }

    @Operation(operationId = "ride", summary = "A ride, for its rider and its driver", description = "404 `not-found`: no such "
            + "ride, or not the caller's. Somebody who only has an offer isn't its driver yet.")
    @MayAnswer(Code.NOT_FOUND)
    @GetMapping("/{rideId}")
    RidePage ride(@Caller Person me, @PathVariable UUID rideId) {
        return views.of(me.id(), rideId).page();
    }

    @Operation(operationId = "cancelRide", summary = "Stop the search, or cancel the match before the pickup",
            description = "`while` is the status the caller saw. Cancelled already: 200. The ride has moved on: 409 `ride-changed` "
                    + "with its `rideStatus`, and nothing happens.")
    @MayAnswer({Code.NOT_FOUND, Code.RIDE_CHANGED})
    @PostMapping("/{rideId}/cancel")
    RidePage cancel(@Caller Person me, @PathVariable UUID rideId, @RequestBody Cancellation cancellation) {
        if (cancellation.seen() == null) {
            throw new InvalidInput("while", "is required");
        }
        return steps.cancel(me.id(), rideId, RideStatus.valueOf(cancellation.seen().name()));
    }

    @Operation(operationId = "car", summary = "Where the car is", description = "Only while the ride is MATCHED or PICKED_UP, else "
            + "404. 503 `car-unavailable` when location-service can't say. The ride itself never waits for this.")
    @MayAnswer({Code.NOT_FOUND, Code.CAR_UNAVAILABLE})
    @GetMapping("/{rideId}/car")
    CarNow car(@Caller Person me, @PathVariable UUID rideId) {
        var view = views.of(me.id(), rideId);
        if (view.ride().status() != RideStatus.MATCHED && view.ride().status() != RideStatus.PICKED_UP) {
            throw new Refused(Code.NOT_FOUND);
        }
        return new CarNow(cars.of(view.driverId()), view.page().serverTime());
    }

    @Operation(operationId = "pickUp", summary = "The rider is in the car",
            description = "No body. 409 `ride-changed` if the ride is neither MATCHED nor PICKED_UP.")
    @MayAnswer({Code.NOT_FOUND, Code.RIDE_CHANGED})
    @PostMapping("/{rideId}/pickup")
    RidePage pickUp(@Caller Person me, @PathVariable UUID rideId) {
        return steps.pickUp(me.id(), rideId);
    }

    @Operation(operationId = "complete", summary = "Arrived: the driver is free again",
            description = "No body. 409 `ride-changed` if the ride is neither PICKED_UP nor COMPLETED.")
    @MayAnswer({Code.NOT_FOUND, Code.RIDE_CHANGED})
    @PostMapping("/{rideId}/complete")
    RidePage complete(@Caller Person me, @PathVariable UUID rideId) {
        return steps.complete(me.id(), rideId);
    }
}
