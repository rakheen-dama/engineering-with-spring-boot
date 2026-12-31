// What checks/journeys.ts tries: what is broken in the fake, and what the journey's first failure must say.

export interface Case {
  journey: string;
  broken?: string;
  /** It isn't broken for this one: it must pass all the same. */
  fine?: boolean;
  says?: RegExp;
  /** What may be nowhere in what it wrote. */
  never?: RegExp;
  /** One of the scripts instead of a journey: without a page. */
  script?: string[];
  env?: () => Record<string, string>;
  /** Only when it is asked for by name. */
  asked?: boolean;
}
export const cases: Case[] = [
  ...["j1", "j2", "j3", "j4", "j5", "j6", "j7", "j8"].map((journey) => ({ journey })),

  // The shared setup.
  { journey: "j1", broken: "kafka-unhealthy", says: /setup: .*\S+-kafka-1 is running, unhealthy/ },
  { journey: "j1", broken: "wrong-project", says: /setup: Project showcase-other isn't whole/ },

  // J1
  { journey: "j1", broken: "slow-ingest", fine: true, says: /^(?![^]*no title moved)[^]*handed in within/ }, // titles move while the burst comes in
  { journey: "j1", broken: "not-empty", says: /last 60 minutes is empty/ },
  { journey: "j1", broken: "slow-count", says: /not in time: counted within 30 s/ },
  { journey: "j1", broken: "claims-early", says: /last 60 minutes is the truth's first 1,000/ },
  { journey: "j1", broken: "counts-twice", says: /last 60 minutes is the truth's first 1,000/ },
  { journey: "j1", broken: "loses-one", says: /last 60 minutes is the truth's first 1,000/ },
  { journey: "j1", broken: "loses-rare", says: /last 60 minutes is the truth's first 1,000|also the titles below rank 1,000/ },
  { journey: "j1", broken: "drops-shard", says: /last 60 minutes is the truth's first 1,000/ },
  { journey: "j1", broken: "merge-short", says: /last 60 minutes is the truth's first 1,000/ },
  { journey: "j1", broken: "locale-ties", says: /last 60 minutes is the truth's first 1,000/ },
  { journey: "j1", broken: "wrong-today", says: /today, this month and ever are right/ },
  { journey: "j1", broken: "two-shards", says: /last 60 minutes is the truth's first 1,000|each of the 2,000 titles is on exactly one shard/ },
  { journey: "j1", broken: "one-shard", says: /shard 1 holds at least 300 of them/ },
  { journey: "j1", broken: "tells-shard", says: /nothing in the answer tells which/ },
  { journey: "j1", broken: "row-missing", says: /no row missing or blank[^]*is missing/ },
  { journey: "j1", broken: "row-blank", says: /no row missing or blank[^]*is blank/ },
  { journey: "j1", broken: "rows-remount", says: /no row missing or blank[^]*got another element/ },
  { journey: "j1", broken: "page-goes-back", says: /no row missing or blank[^]*the revision fell from/ },
  { journey: "j1", broken: "revision-falls", says: /no answer ever went back in time[^]*the revision fell/ },
  { journey: "j1", broken: "mark-back", says: /no row missing or blank[^]*went back by|no answer ever went back in time[^]*went back by/ },
  { journey: "j1", broken: "all-incomplete", says: /no board and no sheet is incomplete/ },
  { journey: "j1", broken: "totals-off", says: /last 60 minutes has 20,000 loans in all/ },
  { journey: "j1", broken: "totals-drift", says: /the totals grew by what was handed in/ },
  { journey: "j1", broken: "doubles-later", says: /still as they were handed in at its end|also the titles below rank 1,000/ },

  // J2
  { journey: "j2", broken: "arrival-time", says: /last 60 minutes 5/ },
  { journey: "j2", broken: "later-unsaid", says: /"?came in later/ },
  { journey: "j2", broken: "sheets-slow", says: /the sheets grew by exactly what came in/ },
  { journey: "j2", broken: "open-too-long", says: /yesterday is open until 7 days after it/ },
  { journey: "j2", broken: "all-incomplete", says: /no board and no sheet is incomplete/ },
  { journey: "j2", broken: "utc-days", env: () => ({ QA_ZONE: "Etc/GMT-5" }), says: /the sheets are those of the network's calendar/ },
  { journey: "j2", broken: "panel-wrong", says: /within 15 s the title's panel/ },
  { journey: "j2", broken: "sheet-page-later", says: /and how many came in later/ },
  { journey: "j2", broken: "slow-count", says: /not in time: within 15 s/ },
  { journey: "j2", broken: "takes-old", says: /422 too-old/ },
  { journey: "j2", broken: "takes-future", says: /422 clock-ahead/ },
  { journey: "j2", broken: "part-counted", says: /none of the refused loans does/ },
  { journey: "j2", broken: "year-zero-sticks", says: /a good request right afterwards is counted within 15 s/ },

  // J3
  { journey: "j3", broken: "counts-repeats", says: /still 100/ },
  { journey: "j3", broken: "race-doubles", says: /a new one that came ten times counts once/ },
  { journey: "j3", broken: "repeats-later", says: /still 100|still as they were handed in/ },
  { journey: "j3", broken: "forgets-keys", says: /still 100/ },
  { journey: "j3", broken: "repeats-unshown", says: /the counting room shows more repeats/ },
  { journey: "j3", broken: "repeats-off-screen", says: /the counting room shows more repeats/ },
  { journey: "j3", broken: "repeats-per-shard", says: /eleven more/ },
  { journey: "j3", broken: "loans-only", says: /both count, as new requests/ },
  { journey: "j3", broken: "key-only", says: /both count, as new requests/ },
  { journey: "j3", broken: "key-without-desk", says: /the other desk's request counts as its own/ },
  { journey: "j3", broken: "pass-unchecked", says: /401 without a pass/ },
  { journey: "j3", broken: "pass-decoded", says: /401 the last one changed/ },
  { journey: "j3", broken: "all-incomplete", says: /no board and no sheet is incomplete/ },
  { journey: "j3", broken: "slow-recovery", says: /not in time: counted within 60 s/ },

  // J4
  { journey: "j4", broken: "window-slow", says: /since minute m−59|within 15 s the page reads A, B, C|exact/ },
  { journey: "j4", broken: "window-sticks", says: /within 10 s of the minute \S+ is gone/ },
  { journey: "j4", broken: "since-unsaid", says: /and it says so/ },
  { journey: "j4", broken: "today-forgets", says: /have kept today and ever/ },
  { journey: "j4", broken: "rows-remount", says: /B's row is the same element|changed its element/ },
  { journey: "j4", broken: "all-incomplete", says: /no board and no sheet is incomplete/ },
  { journey: "j4", broken: "slow-count", says: /not in time: within 15 s/ },

  // J5
  { journey: "j5", broken: "says-live", says: /within 15 s of the kill the (board|page) says `stopped`/ },
  { journey: "j5", broken: "stamps-now", says: /within 15 s of the kill the (board|page) says `stopped`/ },
  { journey: "j5", broken: "page-live", says: /within 15 s of the kill the page says `stopped`/ },
  { journey: "j5", broken: "time-now", says: /no answer ever went back in time[^]*other figures/ },
  { journey: "j5", broken: "line-now", says: /Counting has stopped/ },
  { journey: "j5", broken: "board-dark", says: /within 15 s of the kill the (board|page) says `stopped`/ },
  { journey: "j5", broken: "needs-counter", says: /every request still gets its 202/ },
  { journey: "j5", broken: "slow-recovery", says: /not in time: counted within 60 s/ },
  { journey: "j5", broken: "live-too-soon", says: /exact|never `live` before they were counted/ },
  { journey: "j5", broken: "crash-recounts", says: /exact/ },
  { journey: "j5", broken: "crash-loses", says: /exact/ },
  { journey: "j5", broken: "half-counts", says: /what the dead process had half sent counts not at all or once/ },
  { journey: "j5", broken: "ingest-forgets", says: /what the dead process had half sent counts not at all or once/ },
  { journey: "j5", broken: "all-incomplete", says: /no board and no sheet is incomplete/ },
  { journey: "j5", broken: "tx-holds", says: /not in time: counted within 45 s/ },

  // J6
  { journey: "j6", broken: "says-live", says: /within 15 s the (board|page) says `stopped`/, never: /everything is there again/ },
  { journey: "j6", broken: "quarter-missing", says: /within 15 s the (board|page) says `stopped`/ },
  { journey: "j6", broken: "quarter-once", says: /never a list with a quarter missing/ },
  { journey: "j6", broken: "all-incomplete", says: /no board and no sheet is incomplete/ },
  { journey: "j6", broken: "counter-stuck", says: /not in time: counted within 60 s/ },
  { journey: "j6", broken: "counter-crashes", says: /recovered without anyone touching it/ },
  { journey: "j6", broken: "outage-loses", says: /exact/ },
  { journey: "j6", broken: "needs-shards", says: /every request gets its 202, though a shard is away/ },
  { journey: "j6", broken: "page-live", says: /within 15 s the page says `stopped`/ },

  // J7
  { journey: "j7", broken: "busy-instead", says: /a request gets 503 not-recorded/ },
  { journey: "j7", broken: "slow-503", says: /within 5 s/ },
  { journey: "j7", broken: "says-live", says: /within 15 s the (board|page) says `stopped`/ },
  { journey: "j7", broken: "board-needs-kafka", says: /within 15 s the (board|page) says `stopped`/ },
  { journey: "j7", broken: "waiting-unsaid", says: /the desks' screen shows requests waiting/ },
  { journey: "j7", broken: "never-drains", says: /within 90 s no request is waiting/ },
  { journey: "j7", broken: "own-twice", says: /the test's own request counts once/ },
  { journey: "j7", broken: "lost-twice", says: /ever: all 600 titles compared, 0 differ/ },
  { journey: "j7", broken: "lost-twice,compare-lies", says: /every loan the desks handed in, once/ },
  { journey: "j7", broken: "all-incomplete", says: /no board and no sheet is incomplete/ },
  { journey: "j7", broken: "compares-590", says: /ever: all 600 titles compared, 0 differ/ },

  // J8
  { journey: "j8", broken: "offline-unsaid", says: /within 8 s the page says `offline`/ },
  { journey: "j8", broken: "offline-empties", says: /every row of them/ },
  { journey: "j8", broken: "offline-no-time", says: /and their time/ },
  { journey: "j8", broken: "replays-old", says: /no revision is lower than the last one the page saw/ },
  { journey: "j8", broken: "needs-reload", says: /the page is `live` again within 15 s of ready/ },
  { journey: "j8", broken: "page-reloads", says: /the page was loaded again|Execution context was destroyed/ },
  { journey: "j8", broken: "all-incomplete", says: /no board and no sheet is incomplete/ },
  { journey: "j8", broken: "redis-older", says: /with the same revision as before Redis died/ },
  { journey: "j8", broken: "busy-burst", fine: true },
  { journey: "j8", broken: "dark-burst", says: /before Redis dies every board and sheet can be read[^]*503 figures-unavailable/ },
  { journey: "j8", broken: "sheets-gone", says: /the last figures are back, sheets included/ },
  { journey: "j8", broken: "redis-live", says: /the line says `stopped`|with the same revision as before Redis died/ },
  { journey: "j8", broken: "slow-recovery", says: /within 60 s of the start the (page|board) is `live`/ },

  // The scripts of exploratory/ and load/.
  { journey: "frozen", script: ["exploratory/frozen.ts"] },
  { journey: "frozen", script: ["exploratory/frozen.ts", "loan-counter", "20"], broken: "thaw-recounts", says: /WRONG loan-counter frozen for 20 s: counted within 90 s, and exact: \S+, revision \d+: / },
  { journey: "frozen", script: ["exploratory/frozen.ts", "redis", "20"], broken: "redis-hidden", says: /WRONG redis frozen: every question gets 503/ },
  { journey: "frozen", script: ["exploratory/frozen.ts", "kafka", "20"], broken: "busy-instead,slow-503", says: /WRONG kafka frozen: handing in gets 503 within 5 s/ },
  { journey: "ten-kills", script: ["exploratory/ten-kills.ts", "loan-counter,loan-ingest", "10"] },
  { journey: "ten-kills", script: ["exploratory/ten-kills.ts", "loan-counter", "3"], broken: "crash-recounts", says: /WRONG loan-counter killed 3 times.*exact: \S+, revision \d+: / },
  { journey: "ten-kills", script: ["exploratory/ten-kills.ts", "loan-ingest", "3"], broken: "half-counts", says: /WRONG loan-ingest killed 3 times.*exact: \S+, revision \d+: / },
  { journey: "down-up", script: ["exploratory/down-up.ts"] },
  { journey: "down-up", script: ["exploratory/down-up.ts"], broken: "up-loses", says: /WRONG down and up in the middle of a burst: .*exact: \S+, revision \d+: / },
  { journey: "copies", script: ["exploratory/copies.ts"] },
  { journey: "copies", script: ["exploratory/copies.ts"], broken: "copies-idle", says: /WRONG the two loan-counters share the partitions/ },
  { journey: "copies", script: ["exploratory/copies.ts"], broken: "wget-mute", says: /WRONG the second gateway takes the same request: docker exec/, never: /Bearer|qa-1\./ },
  { journey: "incomplete", script: ["exploratory/incomplete.ts"] },
  { journey: "incomplete", script: ["exploratory/incomplete.ts"], broken: "gap-unsaid", says: /WRONG the day three days ago/ },
  { journey: "unreadable", script: ["exploratory/incomplete.ts", "unreadable"] },
  { journey: "unreadable", script: ["exploratory/incomplete.ts", "unreadable"], broken: "unreadable-sticks", says: /WRONG it is set aside/ },
  { journey: "audit", script: ["exploratory/audit.ts"] },
  { journey: "audit", script: ["exploratory/audit.ts"], broken: "books-off", says: /WRONG shard 0: a title's months are the sum of its days: hw-0001 5 4/ },
  { journey: "burst", script: ["load/burst.ts", "20000,100000", "50", "100", "20"] },
  { journey: "burst", script: ["load/burst.ts", "20000"], broken: "counts-repeats,half-lost", says: /WRONG 20000 loans: counted within 120 s, and exact: \S+, revision \d+: / },
  { journey: "burst", script: ["load/burst.ts", "20000"], broken: "wrong-project", says: /^setup: Project showcase-other isn't whole[^\n]*\s*$/ },
  // Waits for a time of day: a zone where the next full hour is midnight.
  { journey: "change-of-day", script: ["exploratory/change-of-day.ts"], env: nearMidnight, asked: true },
  { journey: "change-of-day", script: ["exploratory/change-of-day.ts"], env: nearMidnight, asked: true, broken: "day-late", says: /WRONG within 10 s of midnight Today is the new day/ },
];

/** Etc/GMT-5 is five hours ahead of UTC. */
function nearMidnight(): Record<string, string> {
  const ahead = 24 - ((new Date().getUTCHours() + 1) % 24);
  return { QA_ZONE: ahead === 24 ? "Etc/UTC" : ahead <= 14 ? `Etc/GMT-${ahead}` : `Etc/GMT+${24 - ahead}` };
}
