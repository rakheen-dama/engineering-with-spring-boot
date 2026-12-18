package com.engineeringwithspringboot.showcase.contention.app.support;

/**
 * The order in which every transaction takes its row locks. It is written down here and nowhere else; a new path must
 * fit into it. Two transactions can only deadlock if each holds something the other wants, which needs two of them to
 * take the same two locks in opposite orders. With one order for everybody that can't happen.
 *
 * <ol>
 *   <li><b>{@code customer_limits}</b>, the buyer's row for the event ({@code CustomerLimit.lock}).</li>
 *   <li><b>{@code orders}</b>, the one order being paid or released. (A new order's row is visible to nobody else
 *       until commit, so inserting it can happen anywhere.)</li>
 *   <li><b>{@code seats}</b>, always {@code ORDER BY row_index, seat_number}, whether the buyer named the seats, asked
 *       for the best ones, or is paying for or giving up those of an order. Within an event that is one fixed order.</li>
 *   <li><b>{@code standing_tiers}</b>, the tier's ledger row: to refill the pool, or to pay.</li>
 * </ol>
 *
 * <table>
 *   <caption>Who takes what</caption>
 *   <tr><th>path</th><th>limit</th><th>order</th><th>seats</th><th>tier</th></tr>
 *   <tr><td>hold</td><td>yes</td><td>new row</td><td>yes</td><td>only to refill the pool</td></tr>
 *   <tr><td>pay</td><td>yes</td><td>yes</td><td>yes</td><td>if it has standing tickets</td></tr>
 *   <tr><td>release</td><td>yes</td><td>yes</td><td>yes</td><td>no</td></tr>
 *   <tr><td>sweeper</td><td>no</td><td>yes, {@code SKIP LOCKED}</td><td>no</td><td>no</td></tr>
 *   <tr><td>retention</td><td>no</td><td>yes, {@code SKIP LOCKED}</td><td>yes, {@code SKIP LOCKED}</td><td>no</td></tr>
 * </table>
 *
 * <p>The sweeper and retention hold many rows at once, in no particular order. They can do so because they never wait
 * for one: a transaction that waits for nobody can't be part of a deadlock.
 *
 * <p>{@code reservation_units} has no place in the order because nobody ever waits for one of its rows: they are taken
 * with {@code SKIP LOCKED}. Foreign keys take {@code FOR KEY SHARE} on the row they point to, which waits only for a
 * {@code FOR UPDATE} (or a delete) on it: those rows are locked by the same transaction already ({@code seats},
 * {@code orders}, {@code standing_tiers}) or never locked at all ({@code events}).
 *
 * <p><b>The clock is read last.</b> Paying compares the hold's deadline with a time read after all four locks are
 * held. Whoever else may have judged the hold lapsed (a new hold taking the seat, a refill counting live holds, the
 * limit counting the buyer's) did so under one of those locks, so at an earlier time: if any of them saw it lapsed,
 * so does the payment. With {@code now()}, the time the transaction began, a payment that waited for a lock across its
 * own deadline would go through although its tickets had been given to somebody else.
 */
public final class LockOrder {

    private LockOrder() {
    }
}
