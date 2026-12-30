import { useEffect, useMemo, useState } from "react";
import { cn } from "@/lib/utils";
import { CityMap } from "../map/CityMap";
import { Car, Destination, Lane, Pickup } from "../map/marks";
import { clock, minutes, money, pingsInstead, secondsLeft } from "../logic/format";
import { metresBetween, type Place } from "../logic/geo";
import { distance, whereabouts } from "../logic/names";
import { Kerb, Notice, Pair, Pairs, Plate, Quiet, Stone } from "../app/components";
import { useFacts, useSearchLink, useTitle, type Shown } from "../app/context";
import { keptDuty } from "../app/keep";
import { MapAndPanel } from "../app/Layout";
import { useTicking } from "../app/live";
import { usePhone, type Heard, type PhoneLine } from "../app/phones";
import { PlaceInput } from "../app/PlaceInput";
import { askedFor, startingAt } from "../app/route";
import type { Person } from "../app/types";

/** The driver's phone, to look at: it runs in its worker, also when this screen isn't there. */
export function Drive({ me, line }: { me: Person; line: PhoneLine }) {
  const phone = usePhone(line);
  const { duty, offer, ride } = phone;
  useTitle(offer ? "An offer" : "Drive");
  const start = useMemo(() => askedFor() ?? line.heard.place ?? keptDuty(me.id) ?? startingAt(), [line, me.id]);
  const [chosen, setChosen] = useState<Place | null>(phone.place);
  useEffect(() => void (phone.place && setChosen(phone.place)), [phone.place?.lat, phone.place?.lng]); // eslint-disable-line react-hooks/exhaustive-deps -- by what it is
  const working = duty === "on" || duty === "not-found";
  const elsewhere = duty === "elsewhere";
  const put = (place: Place | null) => {
    setChosen(place);
    if (place && working) line.send({ do: "put-at", place });
  };
  const mayMove = !elsewhere && !(ride && working); // on a ride it drives by itself
  const card = elsewhere ? null : offer;
  const waiting = card ?? (!elsewhere && ride?.status === "MATCHED" ? ride : null);
  const goal = elsewhere ? null : ride ? (ride.status === "MATCHED" ? ride.pickup : ride.destination) : (card?.pickup ?? null);

  const search = useSearchLink();
  const facts: Shown[] = [...phone.facts];
  if (working) facts.unshift({ key: "pings", text: `${pingsInstead(phone.pings, phone.shiftMs)} on this shift` });
  const about = ride?.rideId ?? offer?.rideId;
  if (about && search(about)) facts.push({ key: "search", text: "This ride's search in Temporal", href: search(about) });
  useFacts(facts);

  const fitKey = card ? card.offerId : ride && !elsewhere ? `${ride.rideId} ${ride.status}` : "";
  const shownRide = elsewhere ? null : ride;
  return (
    <MapAndPanel
      map={
        <CityMap label="Your car and where it has to go." start={start} fitKey={fitKey} places={[chosen, goal].filter((p) => p !== null)} pins={[chosen, waiting?.pickup ?? null, shownRide?.destination ?? null].filter((p) => p !== null)} onPick={mayMove ? put : undefined} className="size-full">
          {(at) => (
            <>
              {shownRide?.status === "MATCHED" && <Lane at={at} from={shownRide.pickup} to={shownRide.destination} faint />}
              {chosen && goal && <Lane at={at} from={chosen} to={goal} />}
              {shownRide && <Destination at={at} place={shownRide.destination} />}
              {waiting && <Pickup at={at} place={waiting.pickup} word={`${waiting.riderName} waits here`} />}
              {chosen && <Car at={at} place={chosen} towards={goal} word="You" ms={1000} testId="my-car" />}
            </>
          )}
        </CityMap>
      }
      kerb={card ? <OfferKerb phone={phone} /> : <Kerb edge stones={60} painted={working ? [{ from: 0, to: 60, colour: "var(--paint)" }] : []} />}
    >
      <Duty phone={phone} line={line} me={me} />
      {phone.notAnswering && !elsewhere && <Notice tone="error" testId="not-answering">{phone.notAnswering}</Notice>}
      {!elsewhere && <NewsAndRest phone={phone} line={line} />}
      {card && <OfferCard phone={phone} line={line} />}
      {shownRide && <RideCard phone={phone} line={line} />}
      {phone.failure && !elsewhere && <Notice tone="error" testId="failure">{phone.failure}</Notice>}
      {!card && !ride && !elsewhere && (
        <>
          <PlaceInput testId="my-place" label="Where you are" place={chosen} near={start} onPlace={put} chosen hint="Click the map, or type a place." />
          {working ? (
            <Stone wide data-testid="off-duty" busy={phone.goingOff} onClick={line.offDuty}>{phone.goingOff ? "Going off duty" : "Go off duty"}</Stone>
          ) : (
            <Stone kind="painted" wide data-testid="on-duty" disabled={!chosen} onClick={() => chosen && line.onDuty(chosen)}>Go on duty</Stone>
          )}
        </>
      )}
      {ride && !working && !elsewhere && (
        <Notice tone="warn" testId="ride-off-duty" action={<Stone data-testid="on-duty" disabled={!chosen} onClick={() => chosen && line.onDuty(chosen)}>Go on duty</Stone>}>You are off duty, so your rider can't see your car. {!chosen && "Click the map to say where you are."}</Notice>
      )}
    </MapAndPanel>
  );
}

const DUTY = {
  off: "You are off duty",
  on: "You are on duty",
  "not-found": "Riders can't find you right now",
  elsewhere: "You are on duty in another tab",
  refused: "You are off duty",
};

function Duty({ phone, line, me }: { phone: Heard; line: PhoneLine; me: Person }) {
  const { duty, pings, refusal, offer, ride } = phone;
  const quiet = (offer || ride) && duty === "on";
  return (
    <section data-testid="duty" data-state={duty} data-pings={pings} aria-live="polite" className={cn("space-y-3", quiet && "text-sm")}>
      <div className="flex items-center justify-between gap-3">
        <h1 className={quiet ? "font-semibold" : "font-sign text-3xl leading-none"}>{DUTY[duty]}</h1>
        {!quiet && me.plate && <Plate>{me.plate}</Plate>}
      </div>
      {duty === "off" && !phone.goingOff && !offer && !ride && <p className="text-muted-foreground">Say where you are and go on duty. Offers come one at a time, and you have ten seconds for each.</p>}
      {duty === "on" && !quiet && <p className="text-muted-foreground">Offers come here. This tab may stay in the background.</p>}
      {duty === "not-found" && <Notice tone="warn">Your place hasn't reached Kerbline for ten seconds. We send it again every two seconds.</Notice>}
      {duty === "elsewhere" && <p className="text-muted-foreground">Offers and rides are shown there. When that tab is closed, this one takes over.</p>}
      {duty === "refused" && refusal && <Notice tone="error" testId="refusal">{refusal}</Notice>}
      {duty === "refused" && (offer || ride) && <Stone onClick={() => phone.place && line.onDuty(phone.place)}>Go on duty</Stone>}
    </section>
  );
}

function NewsAndRest({ phone, line }: { phone: Heard; line: PhoneLine }) {
  const { news, restingUntil, restLeftMs, at, doing } = phone;
  const resting = !!restingUntil && restLeftMs - (performance.now() - at) > 0;
  useTicking(1000, resting);
  return (
    <>
      {news && <Notice tone={news.kind === "finished" ? "ok" : news.kind === "too-late" ? "error" : "warn"} testId={news.kind}>{news.text}</Notice>}
      {resting && (
        <Notice tone="warn" testId="resting" action={<Stone kind="painted" data-testid="back" busy={doing === "back"} onClick={() => line.send({ do: "back" })}>I'm back</Stone>}>
          You missed an offer. No new ones until {clock(restingUntil)}.
        </Notice>
      )}
    </>
  );
}

const offerLeft = (phone: Heard) => secondsLeft(phone.offerLeftMs - (performance.now() - phone.at));

function OfferKerb({ phone }: { phone: Heard }) {
  useTicking(200);
  return <Kerb edge stones={10} painted={[{ from: 0, to: offerLeft(phone), colour: "var(--paint)" }]} />;
}

function OfferCard({ phone, line }: { phone: Heard; line: PhoneLine }) {
  useTicking(200);
  const offer = phone.offer!;
  const left = offerLeft(phone);
  const away = phone.place && distance(metresBetween(phone.place, offer.pickup));
  return (
    <section data-testid="offer" data-offer={offer.offerId} data-ride={offer.rideId} aria-label="An offer" className="space-y-4">
      <div className="flex items-end justify-between gap-4">
        <h2 role="alert" className="font-sign text-3xl leading-none [overflow-wrap:anywhere]">{offer.riderName} needs a ride</h2>
        <p data-testid="offer-countdown" role="timer" className="font-sign text-6xl leading-none whitespace-nowrap tabular-nums">{left} s</p>
      </div>
      <Pairs>
        <Pair name="Pickup">{whereabouts(offer.pickup)}{away && `, ${away} from you`}</Pair>
        <Pair name="Trip">{distance(offer.metres)}, about {minutes(offer.seconds)}</Pair>
        <Pair name="Pays"><span className="font-semibold">{money(offer.cents)}</span></Pair>
      </Pairs>
      <div className="grid grid-cols-2 gap-3">
        <Stone data-testid="decline" busy={phone.doing === "decline"} disabled={phone.doing === "accept"} onClick={() => line.send({ do: "decline" })}>No, thanks</Stone>
        <Stone kind="painted" data-testid="accept" busy={phone.doing === "accept"} disabled={phone.doing === "decline"} onClick={() => line.send({ do: "accept" })}>{phone.doing === "accept" ? "Accepting" : "Accept"}</Stone>
      </div>
    </section>
  );
}

function RideCard({ phone, line }: { phone: Heard; line: PhoneLine }) {
  const ride = phone.ride!;
  const { doing } = phone;
  const waiting = ride.status === "MATCHED";
  const metres = phone.place ? metresBetween(phone.place, waiting ? ride.pickup : ride.destination) : null;
  return (
    <section data-testid="ride" data-ride={ride.rideId} data-status={ride.status} className="space-y-4">
      <h2 aria-live="polite" className="font-sign text-3xl leading-none [overflow-wrap:anywhere]">{waiting ? `Pick up ${ride.riderName}` : `Drive ${ride.riderName} there`}</h2>
      {metres !== null && <p>{metres < 30 ? (waiting ? "You are at the pickup." : "You are there.") : `${distance(metres)} to go.`}</p>}
      <Pairs>
        <Pair name="Pickup">{whereabouts(ride.pickup)}</Pair>
        <Pair name="Destination">{whereabouts(ride.destination)}</Pair>
        <Pair name="Pays"><span className="font-semibold">{money(ride.cents)}</span></Pair>
      </Pairs>
      {waiting ? (
        <div className="grid grid-cols-2 gap-3">
          <Stone data-testid="cancel" busy={doing === "cancel"} disabled={doing === "pick-up"} onClick={() => line.send({ do: "cancel" })}>Cancel this ride</Stone>
          <Stone kind="painted" data-testid="pick-up" busy={doing === "pick-up"} disabled={doing === "cancel"} onClick={() => line.send({ do: "pick-up" })}>Picked up</Stone>
        </div>
      ) : (
        <Stone kind="painted" wide data-testid="finish" busy={doing === "finish"} onClick={() => line.send({ do: "finish" })}>Finish the ride</Stone>
      )}
    </section>
  );
}

export const NotADriver = ({ name }: { name: string }) => <Quiet testId="drivers-only" className="mx-auto max-w-3xl px-4 py-10 text-lg">{name} doesn't drive. Choose a driver at the top to see this screen.</Quiet>;
