# QA summary: top-k (Dueslip)

## Run 1: local, independent

**Run:** 2027-01-01 (01:57 to 04:51 UTC), local (Docker Compose), branch `showcase/top-k` at `cb22a44a`, after `run.sh reset` and `run.sh up` with the five images built anew. By an agent that built, reviewed and integrated none of the app. Everything ran alone on the machine (`quiet.sh`). Report folder:
`qa/reports/2027-01-01-0357-local/` (logs, stats, traces, videos, pictures; local, not committed); the scripts written for this run are `qa/exploratory/qa-*.ts`, with books and an audit of their own that share nothing with `qa/support`.

**All journeys pass (8 of 8, 10.4 min, once, no retries). No blocker, 1 major finding, 6 minor.** In 79 outages and freezes and two loads of ten minutes, 4.49 million loans were handed in: every one is in the shards exactly once, and none of the 444,881 answers and looks into the shards that were held against the books claimed more than was true.

### Journeys (01:59:03 to 02:09:28 UTC)

| | Result | Key numbers |
|---|---|---|
| J1 a burst over four shards | ✅ 22 s | 20,000 loans handed in within 7.2 s, none sent again |
| J2 the van comes back | ✅ 21 s | |
| J3 the same request again | ✅ 44 s | |
| J4 the hour moves on | ✅ 2.7 min | |
| J5 killed in the middle | ✅ 1.3 min | loan-counter killed with 37% counted; loan-ingest's last answer other than 202 came 18.1 s after its kill |
| J6 a shard is gone, then all | ✅ 2.0 min | counted 13.1 and 12.7 s (60) after they were back; every request got its 202 |
| J7 Kafka is gone | ✅ 1.4 min | |
| J8 never back in time | ✅ 1.6 min | |

`up` on an empty system, with building the images: 92 s. No container restarted or was killed for memory. Highest memory: gateway 372 of 448 MiB, loan-ingest 302 of 448, loan-counter 290 of 640, top-titles 273 of 384, desks 235 of 384, postgres 149 of 512, kafka 452 of 768, redis 14 of 128, jaeger 159 of 384.

### Findings

No blocker.

**Major**

- **M1. Whoever has had the page open before keeps the old page after an upgrade, and reloading doesn't help.** The page (`/` and every screen's address) is sent with `Cache-Control: no-cache`, so that a browser asks again each time, as `UiFiles.java` intends. But the gateway answers that question by the file's date, and in the image every file is dated 1980-01-01
  (`Last-Modified: Tue, 01 Jan 1980 00:00:01 GMT`, no `ETag`). So any build answers 304 "not modified" to a browser that holds any other build's page. It goes on with the old page, and with its script, which it may keep for a year; if it has thrown that script away, the screen stays **empty**, because the new build answers 404 for the old script's name.
  Seen 4 of 4: twice the old app, twice the empty page, after coming back and after a reload alike. Only a reload past the cache or clearing it helps, and nobody is told. It will hide the fixes of this round, too, from a browser that has seen the app before.
  Every showcase app is at `localhost:31100`. At least uber, strava, digital-wallet and youtube send their page by the same few lines, so a browser that was at one of them may well show its page here (read in the code, not tried).
  Repeat: `curl -s -o /dev/null -w '%{http_code}\n' -H 'If-Modified-Since: Tue, 01 Jan 1980 00:00:01 GMT' http://127.0.0.1:31100/` answers 304. In a browser, in `qa/`: `npx playwright test -c exploratory/playwright.config.ts qa-upgrade` (a small proxy plays the build of before, with the gateway's own headers; both tests fail now).
  **Cause:** the date, as above. No fix was tried; for the page's files the date would have to go (`setUseLastModified(false)`), or an `ETag` of the content to come, which says what has changed.

**Minor**

- **m1. A sheet's `countedUpTo` can go back by about a second.** For a moment after a sheet has changed, `GET /v1/sheets/{kind}/{id}` answers with the sheet's own time, and then, for the same revision, with the list's, which was read a little earlier: `2027-01-01T00Z`, revision 24, 03:50:00.076 and then 03:49:58.965. The figures are the same, and both times are true. Seen 5 times in about two and a half hours of asking.
  `Figures.sheet` takes the list's times whenever the revisions agree, also if the sheet's are later. Repeat: `node exploratory/qa-faults.ts slow-kafka` prints it, not in every run.
- **m2. A body that names `loans` twice gets a 202, and only the second list counts** (`{"loans":[…],"loans":[…]}`). `accepted` says how many were taken, so a desk could notice. Seen 3 of 3. Every other odd body was a 400. Repeat: `node exploratory/qa-handing-in.ts`.
- **m3. While the network says nothing, a press on another window seems to do nothing.** With a stalled network (not a cut one) the old window stays chosen until the question is given up after 5 s; only a pale line under the pressed tab tells. Seen 6 of 6. It is the contract's 5 s; the figures shown are those of the window that is named.
- **m4. A client's query string is in the traces as it came** (`http.url` of the gateway's call: `…/v1/loans?x=…`), 3 of 3. No query of Dueslip's holds anything private; a desk that put its pass there by mistake would find it in Jaeger.
- **m5. A Kafka that is there but too slow isn't one line in the log.** loan-counter writes an ERROR with a stack trace for every record of a publication that ran out of time (`LoggingProducerListener`, 1 KB each): 37 lines in five bursts of 6 to 9, all while Kafka had 5 to 20% of a CPU. Killed, frozen or cut off it was one line, as it should. Repeat: `node exploratory/qa-faults.ts slow-kafka,slow-ingest+kafka`.
- **m6. As a person would use it** (`qa-look.spec.ts`: 60 pictures at 390×844 and 1440×900, and the wall at four sizes, light and dark, in `look/` and `look-wall/`). It reads well everywhere, nothing is wider than the screen, every stop of the keyboard has a visible ring, and a closed title gives the focus back to its row. Small things:
  - With the keyboard, "Behind the scenes" comes after all 100 rows: 100 stops.
  - A day or month from before Dueslip began is a sheet with "0 loans" and the stamp "final" (24 December, November 2026). True of what was counted, but it reads like a day on which nobody borrowed a book.
  - On a 4K wall there are 20 titles, as on a small one.

### What held

- **No loan lost or doubled, and no claim too much** (`qa-faults.ts`, `qa-books.ts`, `qa-parts.ts`). 79 runs of 39 kinds of outage, each kind at least twice, with forty desks handing in 500 loans a second: now, half a minute ahead, 58 minutes, 3 hours, a day and 5 days ago. Meanwhile the four boards, the list, four sheets and a title were asked all the time, and the
  four shards directly (marks and counts in one statement). Each answer must hold at least every loan whose 202 came before its `countedUpTo`, and at most what had been sent: 352,751 were looked at, 0 were wrong. (Had each claimed 2 s more, every run would have noticed.) The first list that said "all counted" was exact every time, 2.0 to 12.9 s after the last 202, and afterwards
  an audit of the shards (sums, totals, one shard a title, nothing set aside, no gap, no mark in the future) found nothing.

  | Away | Kinds | Handed in, and counted |
  |---|---|---|
  | two or three parts at once: a shard with Kafka or loan-ingest, Redis with loan-counter, Postgres with Kafka, loan-counter with Kafka, top-titles with Redis and Kafka, in both orders | 9 | the last 202 at most 26.4 s after everything was back (lending went on for 5 to 7 s of it) |
  | killed or stopped again and again, 4 to 7 times: Postgres, Kafka, loan-counter, loan-ingest | 5 | at most 20.3 s |
  | frozen, 1 to 90 s: loan-counter, Postgres, Kafka, loan-ingest, gateway, top-titles, Redis; two of them with another part killed meanwhile | 11 | at most 7.1 s; counted 7.2 s later at most |
  | two loan-counters, either one frozen, killed or stopped, also with a shard closed or Postgres frozen | 5 | 7.0 s; counted 3.9 s later at most |
  | all eight at once (a power cut); loan-counter, Kafka or loan-ingest cut off the network | 4 | at most 22.4 s |
  | there, but with 1 to 20% of a CPU: Kafka, Postgres, loan-counter, loan-ingest, Redis, top-titles | 5 | at most 7.4 s |

  The slowest answer to a desk was 2.7 s with Kafka away or slow; 5.2 s with loan-ingest frozen or cut off (the gateway's 504), and none within 10 s with the gateway frozen. Nobody had to touch anything after an outage.
- **2,000 loans a second and 50 open boards for ten minutes** (`qa-load.ts`), every loan and 46,000 answers in the books each time:

  | | Without an outage | loan-counter killed for 20 s; a shard closed for 30 s with loan-ingest killed in it; Kafka killed for 15 s |
  |---|---|---|
  | Handed in and counted | 1,203,500, exact | 1,203,800, exact |
  | Answers to desks other than 202 | none | 1,635 (502, `not-recorded`), all handed in later |
  | A 202 took | 16 ms in the median, 250 ms at most | 17 ms in the median |
  | A look at a board | 6 ms, p99 20 ms; 15,107, none failed | 6 ms, p99 23 ms; 15,147, none failed |
  | Counting was behind | 2.9 s, at most 4.3 s, the same in every minute | at most 40.1 s; under 5 s again 19.3, 3.4 and 23.2 s after each was back |
  | Most memory | top-titles 70% of its limit, loan-ingest 66%, kafka 62%, desks 61%, gateway 60%, loan-counter 47%, postgres 37%; about level after 3 minutes; Kafka's, Postgres's and loan-counter's still rose by a few points | the same within 6 points |

- **Handing in** (`qa-handing-in.ts`, three times): 7 days and 60 s to the half second; the first and last millisecond of a minute, an hour, a day and a month, each looked for on every board and sheet; offsets and nanoseconds; 500 and 501 loans, 65,536 and 65,537 bytes; 19 passes, 6 keys, 21 bodies, 21 odd methods and paths, 19 odd headers (also our own caller token, two
  lengths, chunks); one key from two desks three times each at once, and with three lists; 60 clients that went away before their answer and 30 in the middle of a body; slow bodies (408 after 5 to 6 s). Except for m2, every answer was the contract's, never a 500, and every title exact.
- **Slow callers** (`qa-slow.ts`, twice): 300 connections that trickle a head: nobody noticed. 300 that trickle a body, with or without a pass: about 4 in 10 tries of the real desks were told `busy` and handed in later; the board didn't notice. 300 that ask and never read: some looks were told `busy`; over 4 s after they had gone.
- **Pages** (`qa-pages.spec.ts`), twice each: networks cut or stalled for 5, 20 and 40 s (`offline` after 1.8 to 7.4 s, `live` at most 1.8 s after it was back), answers 1.5 to 7 s late and overtaking each other, clocks an hour or a month off in four time zones, two windows with one hidden, shown again with slow answers ("asking again", not `live`), a frozen tab, a reload at every state,
  21 addresses that lead nowhere, a pointer left on the list, the desks' buttons, and the books compared with the van away and the line cut (0 titles differ). No page ever said `live` over old figures, went back, or showed one window under another's name.
- **The wall for ten minutes** (once, under 2,000 loans a second): 41 windows, 14.8 to 15.2 s each, never without rows, 3.2 MB throughout.
- **Nothing told:** none of 51 secrets and passes in any log or in the traces Jaeger still had (25 million characters). No container was killed for memory or ended by itself.

### Not checked

- A sheet that turns `final` or a key that is forgotten after 8 days; the change of day, `incomplete` and two copies of the other services (done by the integrator, not repeated); clocks that disagree (a stated limit).
- Redis or Postgres wiped alone, a full disk, a lost volume.
- Firefox, Safari, a real phone, a screen reader; k3d.
- M1 with two real builds or two real apps one after the other.
- Logs and traces beyond what a finding needed: that is the observer's.

### Observer

*(to be filled in by the observer)*
