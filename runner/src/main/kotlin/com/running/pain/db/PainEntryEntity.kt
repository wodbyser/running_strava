package com.running.pain.db

import com.running.pain.PainEntry
import com.running.pain.PainRepository
import com.running.pain.PainSpot
import com.running.pain.PainTrend
import com.running.pain.PainWhen
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate

/**
 * Additive table, created by `ddl-auto: update`. One row per logged moment; the owner can add and delete rows, never
 * edit history in place, so what was written down at the time stays visible.
 */
@Entity
@Table(name = "pain_entry")
class PainEntryEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(name = "pain_date", nullable = false) var painDate: LocalDate = LocalDate.EPOCH,
    @Column(name = "spot", nullable = false, length = 24) var spot: String = PainSpot.OTHER.name,
    @Column(name = "severity", nullable = false) var severity: Int = 0,
    @Column(name = "trend", length = 16) var trend: String? = null,
    @Column(name = "when_hurts", length = 16) var whenHurts: String? = null,
    @Column(name = "note", length = 200) var note: String? = null,
    @Column(name = "created_at", nullable = false) var createdAt: Instant = Instant.EPOCH,
)

interface PainEntryJpaRepository : JpaRepository<PainEntryEntity, Long> {
    fun findAllByOrderByPainDateDescIdDesc(): List<PainEntryEntity>
    fun findByPainDateBetweenOrderByPainDateDescIdDesc(from: LocalDate, to: LocalDate): List<PainEntryEntity>
}

@Repository
class PainRepositoryImpl(private val jpa: PainEntryJpaRepository) : PainRepository {

    override fun findAll(): List<PainEntry> = jpa.findAllByOrderByPainDateDescIdDesc().map { it.toEntry() }

    override fun findBetween(from: LocalDate, to: LocalDate): List<PainEntry> =
        jpa.findByPainDateBetweenOrderByPainDateDescIdDesc(from, to).map { it.toEntry() }

    override fun save(
        date: LocalDate,
        spot: PainSpot,
        severity: Int,
        trend: PainTrend?,
        whenItHurts: PainWhen?,
        note: String?,
    ): PainEntry = jpa.save(
        PainEntryEntity(
            painDate = date,
            spot = spot.name,
            severity = severity,
            trend = trend?.name,
            whenHurts = whenItHurts?.name,
            note = note?.trim()?.takeIf { it.isNotEmpty() }?.take(200),
            createdAt = Instant.now(),
        ),
    ).toEntry()

    override fun delete(id: Long) {
        if (jpa.existsById(id)) jpa.deleteById(id)
    }

    private fun PainEntryEntity.toEntry() = PainEntry(
        id = id ?: 0,
        date = painDate,
        spot = PainSpot.parse(spot) ?: PainSpot.OTHER,
        severity = severity.coerceIn(PainEntry.MIN_SEVERITY, PainEntry.MAX_SEVERITY),
        trend = PainTrend.parse(trend),
        whenItHurts = PainWhen.parse(whenHurts),
        note = note,
    )
}
