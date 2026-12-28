package com.nyoike.myday.business.data

import android.content.ContentResolver
import androidx.core.net.toUri
import com.nyoike.myday.business.model.*
import java.io.*
import java.security.SecureRandom
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Operations on an explicitly selected document. No storage permissions or background exports. */
interface LedgerFiles {
    /** Writes one encrypted snapshot. A failed stream close must fail the operation too. */
    suspend fun export(uri: String, ledger: Ledger, password: CharArray)

    /** Saves a user-requested readable summary. The UI discloses that this file is unencrypted. */
    suspend fun writeReport(uri: String, text: String)

    /** Decrypts and validates into memory for review, without changing the database. */
    suspend fun read(uri: String, password: CharArray): Ledger
}

/**
 * Android document-provider boundary. The caller owns passphrase cleanup and the picker.
 * @property resolver Application resolver retained independently of any Activity.
 */
internal class AndroidLedgerFiles(private val resolver: ContentResolver) : LedgerFiles {
    /** Encode first, then write only authenticated ciphertext to the user-selected destination. */
    override suspend fun export(uri: String, ledger: Ledger, password: CharArray) = withContext(Dispatchers.IO) {
        val bytes = LedgerBackup.encode(ledger, password)
        val stream = resolver.openOutputStream(uri.toUri(), "wt") ?: throw IOException()
        stream.use { it.write(bytes) }
    }

    /** Write a UTF-8 report to a newly selected document and wait for a successful close. */
    override suspend fun writeReport(uri: String, text: String) = withContext(Dispatchers.IO) {
        val stream = resolver.openOutputStream(uri.toUri(), "wt") ?: throw IOException()
        stream.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
    }

    /** Reads a bounded file off the UI thread, closing the provider stream on every exit. */
    override suspend fun read(uri: String, password: CharArray): Ledger = withContext(Dispatchers.IO) {
        val stream = resolver.openInputStream(uri.toUri()) ?: throw IOException()
        stream.use { LedgerBackup.decode(it, password) }
    }
}

/**
 * Versioned, business-only portable file. The fixed header identifies the format and
 * carries a fresh salt and nonce. The private payload uses the platform AES-GCM and
 * PBKDF2 implementations. Never use Java object deserialization on an imported file.
 * No key or passphrase is saved beside the ciphertext.
 */
internal object LedgerBackup {
    /** Four bytes spelling MDB followed by format version one. Unsupported versions fail closed. */
    private const val HEADER = 0x4D444201

    /** Version two appends monthly records inside the authenticated body. Version one stays readable. */
    private const val MONTH_HEADER = 0x4D444202

    /** Version three adds one business name and its recurring terms inside the authenticated envelope. */
    private const val PLAN_HEADER = 0x4D444203

    /** Bound memory before decryption or allocation from provider-supplied lengths. */
    private const val MAX_BYTES = 16 * 1024 * 1024

    /** Provides independent randomly generated salt and nonce bytes on each export. */
    private val random = SecureRandom()

    /**
     * Derives a per-file key and binds the version header to the authentication tag.
     * Password material is cleared from the key specification even on provider errors.
     */
    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, nonce: ByteArray, header: Int): Cipher {
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                updateAAD(byteArrayOf(0x4D, 0x44, 0x42, header.toByte()))
            }
        } finally {
            key.fill(0)
        }
    }

    /** Serializes optional numbers without overloading zero, which is valid for credit and epoch dates. */
    private fun DataOutputStream.optional(value: Long?) {
        writeBoolean(value != null)
        if (value != null) writeLong(value)
    }

    /** Inverse of the presence-bit encoding used for optional monetary amounts and dates. */
    private fun DataInputStream.optional(): Long? = if (readBoolean()) readLong() else null

    /**
     * Reconciles cumulative components and closing balances after decoding. The authenticated
     * payload includes these independently recomputed figures to catch format or mapping errors.
     */
    private fun totals(ledger: Ledger): List<Long> {
        ledger.validate()
        val report = ledger.report(ledger.entries.maxOfOrNull { it.date } ?: LocalDate.MIN)
        val effects = report.effects.values
        return listOf(effects.sumOf { it.income }, effects.sumOf { it.expense }, effects.sumOf { it.goods },
            effects.sumOf { it.cash.coerceAtLeast(0) }, effects.sumOf { -it.cash.coerceAtMost(0) },
            report.receivable, report.payable, report.stock, report.owner)
    }

    /** Fixed event encoding shared by backup and the receipt used to recover removed details. */
    private fun writeEntry(out: DataOutputStream, row: Entry) {
        out.writeUTF(row.id)
        out.writeLong(row.date.toEpochDay())
        out.writeUTF(row.type.code)
        out.writeLong(row.amount)
        out.writeUTF(row.note)
        out.writeUTF(row.category)
        out.optional(row.cash)
        out.writeUTF(row.party)
        out.optional(row.due?.toEpochDay())
        out.writeLong(row.cost)
        out.writeUTF(row.source.orEmpty())
        out.optional(row.coversFrom?.toEpochDay())
        out.optional(row.coversTo?.toEpochDay())
    }

    /**
     * Identifies the exact independent rows eligible for recovery without saving their
     * descriptions or amounts in the receipt. The encrypted source file authenticates
     * its contents separately. Ordering by ID survives append-only detail recovery.
     */
    fun fingerprint(rows: List<Entry>): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArrayOutputStream()
        val output = DataOutputStream(buffer)
        for (row in rows.sortedBy { it.id }) {
            buffer.reset()
            writeEntry(output, row)
            digest.update(buffer.toByteArray())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Writes events in insertion order with exact integer amounts and stable links. The
     * payload is complete before encryption. The caller supplies and clears [password].
     */
    fun encode(ledger: Ledger, password: CharArray): ByteArray {
        ensure(password.size >= 12, "Use a passphrase with at least 12 characters.")
        val totals = totals(ledger)
        val header = when {
            ledger.business.name != "My business" || ledger.plans.isNotEmpty() -> PLAN_HEADER
            ledger.months.isEmpty() -> HEADER
            else -> MONTH_HEADER
        }
        val raw = ByteArrayOutputStream()
        DataOutputStream(raw).use { out ->
            with(ledger.business) {
                out.writeUTF(id)
                out.writeUTF(currency)
                out.writeUTF(zone)
                out.writeBoolean(stock)
            }
            out.writeInt(ledger.entries.size)
            for (row in ledger.entries) {
                writeEntry(out, row)
                ensure(raw.size() < MAX_BYTES - 128, "Ledger exceeds this backup format’s size limit.")
            }
            totals.forEach(out::writeLong)
            if (header != HEADER) {
                out.writeInt(ledger.months.size)
                for (record in ledger.months) {
                    val snapshot = MonthCodec.encode(record)
                    out.writeInt(snapshot.size)
                    out.write(snapshot)
                    ensure(raw.size() <= MAX_BYTES - 16, "Ledger exceeds this backup format’s size limit.")
                }
            }
            if (header == PLAN_HEADER) {
                out.writeUTF(ledger.business.name)
                out.writeInt(ledger.plans.size)
                for (plan in ledger.plans) {
                    out.writeUTF(plan.id)
                    out.writeUTF(plan.label)
                    out.writeUTF(plan.first.toString())
                    out.writeLong(plan.amount)
                    out.writeInt(plan.rate)
                    out.writeInt(plan.term)
                    out.writeLong(plan.payment)
                    out.writeUTF(plan.stop?.toString().orEmpty())
                    ensure(raw.size() <= MAX_BYTES - 16, "Ledger exceeds this backup format’s size limit.")
                }
            }
        }
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val encrypted = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce, header).doFinal(raw.toByteArray())
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use {
            it.writeInt(header)
            it.write(salt)
            it.write(nonce)
            it.write(encrypted)
        }
        return output.toByteArray()
    }

    /**
     * Authenticates the whole body before parsing any private field. Rejects unknown
     * versions, truncation, invalid links, mismatched totals and unexpected trailing data.
     * The caller presents a generic message for an invalid file or incorrect passphrase.
     */
    fun decode(input: InputStream, password: CharArray): Ledger {
        val source = DataInputStream(input)
        val header = source.readInt()
        require(header in HEADER..PLAN_HEADER)
        val salt = ByteArray(16).also { source.readFully(it) }
        val nonce = ByteArray(12).also { source.readFully(it) }
        val encrypted = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = source.read(buffer)
            if (read < 0) break
            require(read > 0 && encrypted.size() + read <= MAX_BYTES)
            encrypted.write(buffer, 0, read)
        }
        val plain = cipher(Cipher.DECRYPT_MODE, password, salt, nonce, header).doFinal(encrypted.toByteArray())
        try {
            val data = DataInputStream(ByteArrayInputStream(plain))
            val business = Business(data.readUTF(), data.readUTF(), data.readUTF(), data.readBoolean())
            val count = data.readInt()
            require(count in 0..(plain.size / 32))
            val rows = List(count) {
                Entry(data.readUTF(), LocalDate.ofEpochDay(data.readLong()), EntryType.decode(data.readUTF()),
                    data.readLong(), data.readUTF(), data.readUTF(), data.optional(), data.readUTF(),
                    data.optional()?.let(LocalDate::ofEpochDay), data.readLong(), data.readUTF().ifEmpty { null },
                    data.optional()?.let(LocalDate::ofEpochDay), data.optional()?.let(LocalDate::ofEpochDay))
            }
            val base = Ledger(business, rows)
            totals(base).forEach { require(data.readLong() == it) }
            val months = if (header == HEADER) emptyList() else {
                val size = data.readInt()
                require(size in 0..(data.available() / 100))
                List(size) {
                    val length = data.readInt()
                    require(length in 1..minOf(data.available(), MonthCodec.LIMIT))
                    MonthCodec.decode(ByteArray(length).also { data.readFully(it) })
                }
            }
            val profile = if (header == PLAN_HEADER) business.copy(name = data.readUTF()) else business
            val plans = if (header == PLAN_HEADER) {
                val size = data.readInt()
                require(size in 0..(data.available() / 60))
                List(size) {
                    CostPlan(data.readUTF(), data.readUTF(), java.time.YearMonth.parse(data.readUTF()),
                        data.readLong(), data.readInt(), data.readInt(), data.readLong(),
                        data.readUTF().takeIf { it.isNotEmpty() }?.let { java.time.YearMonth.parse(it) })
                }
            } else emptyList()
            require(data.read() == -1)
            return base.copy(business = profile, months = months, plans = plans).also { it.validateHistory() }
        } finally {
            plain.fill(0)
        }
    }
}
