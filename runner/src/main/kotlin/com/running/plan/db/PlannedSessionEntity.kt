package com.running.plan.db

import com.running.plan.PlanRepository
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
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
 * Additive table, created by `ddl-auto: update`. One row per planned day; a blank plan deletes the row instead of
 * storing it, so "no plan" and "rest day" stay different things.
 */
@Entity
@Table(name = "planned_session")
class PlannedSessionEntity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(name = "plan_date", nullable = false, unique = true) var planDate: LocalDate = LocalDate.EPOCH,
    @Column(name = "kind", nullable = false, length = 24) var kind: String = PlannedKind.EASY.name,
    @Column(name = "distance_km") var distanceKm: Double? = null,
    @Column(name = "target_pace_seconds_per_km") var targetPaceSecondsPerKm: Double? = null,
    @Column(name = "note", length = 200) var note: String? = null,
    @Column(name = "updated_at", nullable = false) var updatedAt: Instant = Instant.EPOCH,
)

interface PlannedSessionJpaRepository : JpaRepository<PlannedSessionEntity, Long> {
    fun findByPlanDate(date: LocalDate): PlannedSessionEntity?
    fun findByPlanDateBetweenOrderByPlanDateAsc(from: LocalDate, to: LocalDate): List<PlannedSessionEntity>
}

@Repository
class PlanRepositoryImpl(private val jpa: PlannedSessionJpaRepository) : PlanRepository {

    override fun findBetween(from: LocalDate, to: LocalDate): List<PlannedSession> =
        jpa.findByPlanDateBetweenOrderByPlanDateAsc(from, to).map { it.toPlan() }

    override fun upsert(
        date: LocalDate,
        kind: PlannedKind,
        distanceKm: Double?,
        note: String?,
        targetPaceSecondsPerKm: Double?,
    ): PlannedSession {
        val entity = jpa.findByPlanDate(date) ?: PlannedSessionEntity(planDate = date)
        entity.kind = kind.name
        entity.distanceKm = if (kind.isRest) null else distanceKm
        entity.targetPaceSecondsPerKm = if (kind.isRest) null else targetPaceSecondsPerKm
        entity.note = note?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        entity.updatedAt = Instant.now()
        return jpa.save(entity).toPlan()
    }

    override fun delete(date: LocalDate) {
        jpa.findByPlanDate(date)?.let { jpa.delete(it) }
    }

    private fun PlannedSessionEntity.toPlan() = PlannedSession(
        id = id ?: 0,
        date = planDate,
        kind = PlannedKind.parse(kind) ?: PlannedKind.OTHER,
        distanceKm = distanceKm,
        note = note,
        targetPaceSecondsPerKm = targetPaceSecondsPerKm,
    )
}
