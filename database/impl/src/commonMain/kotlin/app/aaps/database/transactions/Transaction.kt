package app.aaps.database.transactions

import app.aaps.database.DelegatedAppDatabase

/**
 * Base class for database transactions
 * @param T The return type of the Transaction
 */
abstract class Transaction<T> {

    /**
     * Executes the Transaction
     */
    internal abstract suspend fun run(): T

    internal lateinit var database: DelegatedAppDatabase

    /**
     * Whether the changed rows of this transaction reach the change stream (2026-12-31, per explicit request).
     *
     * A transaction that only writes the Nightscout id of a row it has already stored changes nothing a listener can act
     * on, but the row goes to the stream all the same, and `CompatDBHelper` asks only what type the row is, never what
     * changed. So every upload that comes back with an id fired the row's change event a second time and ran the loop
     * again. On 30 Dec, in the hour from 21:00 alone, that was 183 device-status rows and 15 profile-switch rows, and
     * each profile-switch one also re-sent EventNewHistoryData, which recalculates IOB and COB for an answer that cannot
     * differ.
     */
    internal open val publishesChanges: Boolean = true

}