# Acceptance: Benchreel (youtube)

**Shared setup:** `run.sh up` with the local values in `PLAN.md` ("Local-only timings"). The people are Mara and Tomas (makers), Ines and Wil
(learners). Test files are made by ffmpeg in `qa/support`, 1280×720 at 25 frames a second with a keyframe every 2 s and
a tone unless stated. Each journey uploads its own, except the 90 s clip **A**, uploaded once before J3 and made hard to compress:
its 480p needs more than 1.2 Mbit/s (the test checks that in the playlist). "Within N s" runs
from the step's action. *Stalls* are the player's `waiting` events after the first picture. *Pieces* and *tries* are
those shown on the piece map. The browser is **Google Chrome**, not Playwright's own Chromium, which lacks the codecs.

**J1. From a file to a clip that plays.**
1. As Mara, upload a 12 s clip.
   - Until it is ready, Ines can't find it: not on the shelf, and 404 by its address.
   - Within 60 s it is `ready`, with 3 qualities of 3 pieces each, 9 tries. The map filled while it ran.
   - The page sent the file's bytes to the upload address only.
2. As Ines, play it.
   - The picture runs within 5 s and the clip plays to the end without stalls, with sound.
3. Change the first character of the token in a piece's address; ask for a piece without one; ask the upload address for that
   piece with `GET`.
   - 403, 404, 403. Storage itself can't be reached from outside.
4. As Wil, play the same clip.
   - Every piece Ines's player had asked for comes from the edge's cache.
5. As Mara, upload an upright 8 s clip (720×1280).
   - Within 60 s it plays upright, without black bars, and its largest quality is 720 wide.

**J2. The laptop closes halfway through an upload.**
1. As Mara, start uploading a 40 MB file (8 parts). Let four parts arrive, but lose the report of the fourth; cut the
   connection and close the browser.
   - The clip is on My bench as *unfinished*.
2. In a new browser, as Mara, choose a different file of exactly the same size for it.
   - "That isn't the same file." Nothing is sent.
3. Choose the right file.
   - "4 of 8 parts are already here." Exactly parts 5 to 8 are sent.
   - Within 60 s of the last part it is `ready`, with the length of the original.
4. Send *finish the upload* again through the API, twice.
   - 202 both times; one run in Temporal.
5. As Tomas, ask for that upload's addresses.
   - 404.

**J3. The network gets slow; the picture gets coarser, and never stops.**
1. As Ines, with the browser limited to 20 Mbit/s, play clip A with automatic quality.
   - The trail shows 720p within 10 s.
2. As soon as 15 s are buffered, limit the browser to 1.2 Mbit/s.
   - Every piece **first asked for** later than 15 s after the drop is 240p.
   - Up to second 30: no stalls, and the clip's clock has kept pace with the wall clock to within 2 s.
3. At second 30, go back to 20 Mbit/s.
   - Within 20 s pieces of 480p or 720p are asked for. The clip plays to its end: 0 stalls in all.
   - The trail shows the picture falling from 720p to 240p and rising again, and it matches the pieces the edge was asked for.

**J4. Carry on on another device, even when Redis dies.**
1. As Ines in browser 1, play clip A, jump to 0:40, watch for 8 s, pause.
2. In browser 2, as Ines, open the shelf, then the clip.
   - Within 10 s the shelf offers it at 0:48 (±3 s), and it starts there. As Wil there is no such offer.
3. Jump to 1:05 in browser 2 and watch 6 s. Then press play in browser 1.
   - Browser 1 says that you carried on elsewhere. Within 10 s the shelf in browser 1 offers 1:11 (±3 s).
4. In browser 2, jump back to 0:20, watch 6 s, pause and wait 10 s. Open the clip there again.
   - 0:26 (±3 s): going back counts.
5. Play on in browser 2 and kill Redis at once.
   - Within 15 s: "Your position isn't being saved". The clip plays on for 20 s more without a stall.
   - The shelf in another browser offers 0:26 (±8 s), from Postgres.
6. Start Redis, and let browser 2 play 15 s more.
   - The notice is gone, and the clip opened again starts where browser 2 is (±8 s).

**J5. Storage tells us twice, and nobody is there the first time.** Triggered from outside.
1. Stop processing-service. As Tomas, upload a 60 s clip.
   - The upload finishes as always. The clip says "uploaded, waiting for processing". Clip A still plays.
2. Start processing-service.
   - Without anyone pressing anything, the clip is `ready` within 3 minutes.
   - While it is being transcoded, send storage's event for it twice more, through the relay.
   - Both are answered 204. In the end there is one run in Temporal, and 45 pieces took 45 tries.
3. Send the event again. Then delete the finished run in Temporal, wait until it is gone, and send it once more.
   - 204 both times. Within 10 s of the last event the new run ends with "already published". Every published file has the same time
     stamp as before, and the clip never stopped being `ready`.

**J6. processing-service is killed in the middle of a clip.** Triggered from outside.
1. As Tomas, upload a 60 s clip. When at least 5 and at most 25 of its 45 pieces are done, kill processing-service
   (SIGKILL).
   - Clip A still plays. The map keeps what it showed and says processing isn't answering.
2. Start it again at once.
   - Ready within 60 s; the clip is `ready` within 3 minutes of the start.
   - At most 48 tries for 45 pieces: no more than the three that were running were done twice. One run in Temporal.
   - It plays from start to end; its length is 60 s (±0.5 s).

**J7. Storage is gone for two minutes.** Triggered from outside.
1. Fetch every file of clip A once through the edge. Upload a clip B (12 s) and don't play it. Upload a clip C (60 s),
   and when at least 5 of its pieces are done, kill storage.
2. With storage down, as Wil, play clip A for 30 s.
   - 0 stalls; every piece comes from the edge's cache.
3. Open clip B, then try to upload something.
   - Within 20 s: "can't be loaded right now". The upload: 503 `storage-unavailable` within 8 s, and nothing on My bench.
   - Clip C says storage isn't answering and that it will go on. Both services stay ready.
4. Start storage 120 s after the kill.
   - Without anyone pressing anything, clip C is `ready` within 3 minutes. Clip B plays after a reload.

**J8. Files that aren't what they claim.**
1. As Mara, upload each of these, named `.mp4`:
   - a text file; a playlist that names a local file and an address on video-service; a video of 11 minutes; a video
     of 4000×3000 pixels.
   - Within 60 s each is `refused`, with the reason that fits it in plain words (the first two: not a video we can read; then too
     long; then picture too large), and has no published files.
   - video-service never received a request for the address in the playlist. The same request sent by hand is counted, so
     the check can find one.
2. Announce a file of 600 MB. Then send 7 MB to the address of a 5 MiB part.
   - 400 naming the limit; 413, and storage has no such part.
3. Right after step 1, as Tomas, upload a good 12 s clip.
   - `ready` within 90 s: bad files don't hold up good ones.
