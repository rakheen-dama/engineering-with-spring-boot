import { useEffect, useMemo, useRef, useState } from "react";
import { CityMap } from "../map/CityMap";
import { Car, Destination, Lane, Pickup } from "../map/marks";
import { ApiError, inWords } from "../logic/apiError";
import { clock, minutes, money, secondsLeft, several, timeLeft } from "../logic/format";
import { metresBetween, type Place } from "../logic/geo";
import { distance, whereabouts } from "../logic/names";
import { hasCar, isOver } from "../logic/ride";
import { Failure, Kerb, Link, Notice, Pair, Pairs, Plate, Quiet, Stone, textLink } from "../app/components";
import { useFacts, useSearchLink, useTitle } from "../app/context";
import { useTicking } from "../app/live";
import { PlaceInput } from "../app/PlaceInput";
import { useRider, type CarNow, type HeardRide } from "../app/rider";
import { startingAt } from "../app/route";
import { MapAndPanel } from "../app/Layout";

export function RideScreen() {
  useTitle("Ride");
  const rider = useRider();
  const start = useMemo(startingAt, []);
  const [pickup, setPickup] = useState<Place | null>(null);
  const [destination, setDestination] = useState<Place | null>(null);
  const [next, setNext] = useState<"pickup" | "destination">("pickup");
  const { heard, car, fare } = rider;
  const ride = heard?.ride ?? null;
  const active = ride && !isOver(ride.status) ? ride : null;
  const planning = rider.opened && !active;
  /** A ride is being asked for: this trip stands until that is answered. */
  const ordering = rider.asking.busy;

  const search = useSearchLink();
  useFacts(ride ? [...ride.facts, ...(search(ride.rideId) ? [{ key: "search", text: "This ride's search in Temporal", href: search(ride.rideId) }] : [])] : []);

  const change = (which: "pickup" | "destination", place: Place | null) => {
    (which === "pickup" ? setPickup : setDestination)(place);
    rider.anotherTrip();
  };
  const pick = (place: Place) => {
    change(next, place);
    if (next === "pickup" && !destination) setNext("destination");
  };

  const shown = active ?? { pickup, destination };
  const position = car && car !== "unknown" ? car.position : null;
  const places = [shown.pickup, shown.destination, active && position].filter((p): p is NonNullable<typeof p> => !!p);
  // The map goes to what is new on it, and then stays where it is put.
  const fitKey = active ? `${active.rideId} ${active.status} ${!!position}` : fare ? `fare ${fare.fare.fareId}` : "";

  return (
    <MapAndPanel
      map={
        <CityMap label={active ? "Your ride." : "Choose where to go."} start={active?.pickup ?? start} places={places} fitKey={fitKey} pins={[shown.pickup, shown.destination].filter((p) => p !== null)} onPick={planning && !ordering ? pick : undefined} className="size-full">
          {(at) => (
            <>
              {shown.pickup && shown.destination && <Lane at={at} from={shown.pickup} to={shown.destination} faint={active?.status === "MATCHED"} />}
              {active?.status === "MATCHED" && position && <Lane at={at} from={position} to={active.pickup} />}
              {shown.destination && <Destination at={at} place={shown.destination} />}
              {shown.pickup && <Pickup at={at} place={shown.pickup} />}
              {active && position && <Car at={at} place={position} towards={active.status === "MATCHED" ? active.pickup : active.destination} word={active.driver?.name ?? "Your car"} />}
            </>
          )}
        </CityMap>
      }
      kerb={active ? <RideKerb heard={heard!} /> : <Kerb edge stones={60} painted={[]} />}
    >
      {!!rider.notAnswering && <NotAnswering error={rider.notAnswering} />}
      {!rider.opened && !rider.notAnswering && <Quiet className="late">Looking for a ride under way.</Quiet>}
      {rider.note && <Notice testId="note">{rider.note}</Notice>}
      {heard && (active ? <Active heard={heard} car={car} rider={rider} /> : <Over heard={heard} />)}
      {planning && (
        <form className="space-y-4" onSubmit={(e) => {
          e.preventDefault();
          if (pickup && destination) void rider.estimate(pickup, destination);
        }}>
          {!heard && <h1 className="font-sign text-3xl leading-none">Where to?</h1>}
          <PlaceInput testId="pickup" label="Pickup" place={pickup} near={start} disabled={ordering} onPlace={(p) => change("pickup", p)} onFocus={() => setNext("pickup")} chosen={next === "pickup"} hint="Click the map, or type a place." />
          <PlaceInput testId="destination" label="Destination" place={destination} near={start} disabled={ordering} onPlace={(p) => change("destination", p)} onFocus={() => setNext("destination")} chosen={next === "destination"} hint="Click the map, or type a place." />
          <Price rider={rider} ready={!!pickup && !!destination} />
        </form>
      )}
    </MapAndPanel>
  );
}

type Rider = ReturnType<typeof useRider>;

function NotAnswering({ error }: { error: unknown }) {
  // Nobody has this name yet: that isn't an outage.
  const told = error instanceof ApiError && !error.maybeLater ? inWords(error) : null;
  return <Notice tone="error" testId="not-answering">{told ?? "Kerbline isn't answering. Your ride isn't lost."} Asking again.</Notice>;
}

function Price({ rider, ready }: { rider: Rider; ready: boolean }) {
  const { fare, pricing, asking } = rider;
  useTicking(500, !!fare);
  const left = fare ? fare.endsAt - performance.now() : 0;
  const over = !!fare && left <= 0;
  const button = useRef<HTMLDivElement>(null);
  const id = fare?.fare.fareId;
  useEffect(() => void (id && button.current?.scrollIntoView({ block: "nearest" })), [id]);
  const noPrice = pricing.error instanceof ApiError && pricing.error.code === "price-unavailable";
  const { fare: f } = fare ?? {};
  return (
    <>
      {f && !over && (
        <div ref={button} className="scroll-mb-16 space-y-3 border-t-2 border-border pt-4">
          <div className="flex flex-wrap items-end justify-between gap-x-4">
            <p data-testid="price" data-cents={f.cents} className="font-sign text-5xl leading-none tabular-nums">{money(f.cents)}</p>
            <p className="text-muted-foreground">{distance(f.metres)}, about {minutes(f.seconds)}</p>
          </div>
          <p className="text-sm text-muted-foreground">It stays {money(f.cents)} if you ask within <span className="tabular-nums">{timeLeft(left)}</span>.</p>
          <Stone kind="painted" wide data-testid="request" busy={asking.busy} onClick={rider.request}>{asking.busy ? "Asking for a driver" : "Find me a driver"}</Stone>
          <Failure error={asking.error} />
        </div>
      )}
      {over && <Notice tone="warn" testId="price-expired">This price has run out. Ask for a new one.</Notice>}
      {noPrice ? <Notice tone="error" testId="price-unavailable">We can't price this right now. Try again in a moment.</Notice> : <Failure error={pricing.error} />}
      {(!f || over) && <Stone type="submit" kind="painted" wide data-testid="estimate" disabled={!ready || asking.busy} busy={pricing.busy}>{pricing.busy ? "Getting your price" : over || pricing.error ? "Get a new price" : "See the price"}</Stone>}
    </>
  );
}

/** The minute of a search, a stone a second; painted all along while a car is coming. */
function RideKerb({ heard: { ride, at } }: { heard: HeardRide }) {
  useTicking(250, ride.status === "MATCHING");
  const left = ride.status === "MATCHING" ? secondsLeft(Date.parse(ride.matchBy) - Date.parse(ride.serverTime) - (performance.now() - at)) : 60;
  return <Kerb edge stones={60} painted={[{ from: 0, to: left, colour: "var(--paint)" }]} />;
}

function Active({ heard: { ride, at }, car, rider }: { heard: HeardRide; car: CarNow; rider: Rider }) {
  useTicking(250, ride.status === "MATCHING");
  const left = secondsLeft(Date.parse(ride.matchBy) - Date.parse(ride.serverTime) - (performance.now() - at));
  const { cancelling } = rider;
  return (
    <section data-testid="ride" data-ride={ride.rideId} data-status={ride.status} className="space-y-4">
      {ride.status === "MATCHING" ? (
        <>
          <h1 aria-live="polite" className="font-sign text-3xl leading-none">Finding you a driver</h1>
          <div className="flex items-end justify-between gap-4">
            <p data-testid="countdown" role="timer" className="font-sign text-6xl leading-none tabular-nums">{left} s</p>
            <p data-testid="asked" data-count={ride.asked} className="text-right text-muted-foreground">{ride.asked === 0 ? "Nobody asked yet" : `${several(ride.asked, "driver")} asked`}</p>
          </div>
          <p className="text-muted-foreground">{left > 0 ? "We ask one driver at a time, the nearest first. When the minute is over you get a clear answer." : "The minute is over. The answer comes in a moment."}</p>
        </>
      ) : (
        <>
          <h1 aria-live="polite" className="font-sign text-3xl leading-none">{ride.status === "MATCHED" ? "Your driver is on the way" : "You are on your way"}</h1>
          {ride.driver && (
            <div className="flex items-center justify-between gap-4">
              <div className="min-w-0">
                <p data-testid="driver-name" className="text-xl font-semibold [overflow-wrap:anywhere]">{ride.driver.name}</p>
                <p data-testid="driver-car" className="[overflow-wrap:anywhere]">{ride.driver.car}</p>
              </div>
              <Plate testId="driver-plate">{ride.driver.plate}</Plate>
            </div>
          )}
          <WhereIsIt ride={ride} car={car} />
        </>
      )}
      <Pairs>
        <Pair name="From">{whereabouts(ride.pickup)}</Pair>
        <Pair name="To">{whereabouts(ride.destination)}</Pair>
        <Pair name="Price"><span data-testid="ride-price" data-cents={ride.cents}>{money(ride.cents)}</span></Pair>
      </Pairs>
      <Failure error={cancelling.error} />
      {ride.status !== "PICKED_UP" && <Stone wide data-testid="cancel" busy={cancelling.busy} onClick={() => rider.cancel(ride)}>{cancelling.busy ? "Cancelling" : ride.status === "MATCHING" ? "Stop looking" : "Cancel this ride"}</Stone>}
    </section>
  );
}

function WhereIsIt({ ride, car }: { ride: HeardRide["ride"]; car: CarNow }) {
  if (car === "unknown") return <Notice tone="warn" testId="car-unavailable">We don't know where the car is right now. Your ride goes on.</Notice>;
  if (!car || !hasCar(ride.status)) return <p className="text-muted-foreground">Looking where the car is.</p>;
  const metres = metresBetween(car.position, ride.status === "MATCHED" ? ride.pickup : ride.destination);
  const goal = ride.status === "MATCHED" ? "your pickup" : "your destination";
  return (
    <p data-testid="car-distance">
      {metres < 30 ? `The car is at ${goal}.` : `${distance(metres)} from ${goal}.`}
      {/* A phone that is well says so every 20 s. */}
      {car.agoMs > 30_000 && <span className="text-muted-foreground"> Last seen {several(Math.round(car.agoMs / 1000), "second")} ago.</span>}
    </p>
  );
}

function Over({ heard: { ride } }: { heard: HeardRide }) {
  const driver = ride.driver?.name ?? "Your driver";
  return (
    <section data-testid="ride" data-ride={ride.rideId} data-status={ride.status} aria-live="polite" className="space-y-2 border-b-2 border-border pb-5">
      {ride.status === "NO_DRIVERS" ? (
        <div data-testid="nobody-found" className="space-y-2">
          <h1 className="font-sign text-3xl leading-none">Nobody was found</h1>
          <p>{ride.asked === 0 ? "No free driver was near enough within the minute." : `${several(ride.asked, "driver was", "drivers were")} asked, and none could take you within the minute.`} You can get a new price and try again, or move the pickup.</p>
        </div>
      ) : ride.status === "COMPLETED" ? (
        <>
          <h1 className="font-sign text-3xl leading-none">You have arrived</h1>
          <p>{money(ride.cents)}, as agreed{ride.endedAt ? `, at ${clock(ride.endedAt)}` : ""}. It is under <Link to="/trips" className={textLink}>Trips</Link>.</p>
        </>
      ) : (
        <>
          <h1 className="font-sign text-3xl leading-none">{ride.cancelledBy === "DRIVER" ? `${driver} has cancelled` : ride.driver ? "You cancelled this ride" : "You stopped looking"}</h1>
          <p>{ride.cancelledBy === "DRIVER" ? "Get a new price, and we ask somebody else." : ride.driver ? `${driver} has been told.` : "Nobody is coming."}</p>
        </>
      )}
    </section>
  );
}
