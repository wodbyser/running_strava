package com.running.coach.db

import com.fasterxml.jackson.databind.ObjectMapper
import com.running.coach.DailyAdviceSnapshot
import com.running.coach.DailyAdviceSnapshotRepository
import com.running.coach.SnapshotAdvice
import com.running.coach.SnapshotContext
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate

/**
 * Additive table, created by `ddl-auto: update`. One row per calendar day and only ever inserted: there is no update
 * or delete path, so a later recalculation or new data never silently rewrites what was recommended earlier.
 * Advice and context are stored as compact JSON with references to the plan row and completed activities, never as
 * raw Strava/Garmin payloads or streams.
 */
@Entity
@Table(name = "daily_advice_snapshot")
class DailyAdviceSnapshotEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(name = "snapshot_date", nullable = false, unique = true) var snapshotDate: LocalDate = LocalDate.EPOCH,
    @Column(name = "captured_at", nullable = false) var capturedAt: Instant = Instant.EPOCH,
    @Column(name = "advisor_version", nullable = false, length = 32) var advisorVersion: String = "",
    @Column(name = "load_version", nullable = false, length = 32) var loadVersion: String = "",
    @Column(name = "advice_json", nullable = false, columnDefinition = "TEXT") var adviceJson: String = "",
    @Column(name = "context_json", nullable = false, columnDefinition = "TEXT") var contextJson: String = "",
)

interface DailyAdviceSnapshotJpaRepository : JpaRepository<DailyAdviceSnapshotEntity, Long> {
    fun findBySnapshotDate(date: LocalDate): DailyAdviceSnapshotEntity?
    fun findAllByOrderBySnapshotDateDesc(): List<DailyAdviceSnapshotEntity>
}

@Repository
class DailyAdviceSnapshotRepositoryImpl(
    private val jpa: DailyAdviceSnapshotJpaRepository,
    private val mapper: ObjectMapper,
) : DailyAdviceSnapshotRepository {

    /** First write wins. A duplicate date is refused before saving; a concurrent duplicate is caught by the caller. */
    @Transactional
    override fun record(snapshot: DailyAdviceSnapshot): Boolean {
        if (jpa.findBySnapshotDate(snapshot.date) != null) return false
        jpa.saveAndFlush(
            DailyAdviceSnapshotEntity(
                snapshotDate = snapshot.date,
                capturedAt = snapshot.capturedAt,
                advisorVersion = snapshot.advisorVersion,
                loadVersion = snapshot.loadVersion,
                adviceJson = mapper.writeValueAsString(snapshot.advice),
                contextJson = mapper.writeValueAsString(snapshot.context),
            ),
        )
        return true
    }

    override fun findByDate(date: LocalDate): DailyAdviceSnapshot? = jpa.findBySnapshotDate(date)?.toDomain()

    /** Newest first, for browsing history. */
    override fun findAll(): List<DailyAdviceSnapshot> = jpa.findAllByOrderBySnapshotDateDesc().map { it.toDomain() }

    private fun DailyAdviceSnapshotEntity.toDomain() = DailyAdviceSnapshot(
        id = id ?: 0,
        date = snapshotDate,
        capturedAt = capturedAt,
        advisorVersion = advisorVersion,
        loadVersion = loadVersion,
        advice = mapper.readValue(adviceJson, SnapshotAdvice::class.java),
        context = mapper.readValue(contextJson, SnapshotContext::class.java),
    )
}
