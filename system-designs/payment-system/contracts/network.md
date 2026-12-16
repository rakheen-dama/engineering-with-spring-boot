# The card network (stand-in)

Not ours to specify: in real life an acquirer's link to the card networks speaks ISO 8583 over a private connection,
and settlement arrives as files (Visa Base II, Mastercard IPM). The stand-in offers the same operations as JSON over
HTTP, keyed by our transaction id as the reference:

| Operation | Stand-in | Real-world counterpart |
|---|---|---|
| Authorize | `POST /authorizations` `{reference, order, merchant, pan, expMonth, expYear, amount, currency}` | 0100/0200 authorization or financial request |
| Inquire | `GET /authorizations/{reference}` (404: never received) | a status inquiry (an acquirer or processor API) |
| Reverse | `POST /reversals` `{reference}` (404: nothing to void) | 0400 reversal; after a timeout, a "timeout reversal" |
| Settlement file | `GET /settlement-files/{date}`: approvals of that UTC day, not reversed, up to `cutoff` | the daily clearing/settlement file |

An authorization repeated under the same reference gets the first answer again (duplicate detection). Test cards, by
number: `...0002` declined, `...9995` insufficient funds, anything else valid approved. Admin (tests and demo only):
`POST /admin/faults` (`LOST_RESPONSE`, `LOST_REQUEST`, `HOLD`), `POST /admin/release`, `POST /admin/conditions`
(latency, random lost answers), `POST /admin/settlement/omit` (an approval left out of the settlement file),
`GET /admin/authorizations?order=`.
