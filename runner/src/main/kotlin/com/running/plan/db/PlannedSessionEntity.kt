package com.running.plan.db

import com.running.plan.PlanRepository
import com.running.plan.PlannedForm
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.plan.PlannedStep
import com.running.plan.PlannedSteps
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
 *
 * `target_pace_seconds_per_km` is the single target of the first version and stays readable; the band and the
 * structure columns were added later and are nullable, so an old row needs no migration.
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
    @Column(name = "form", length = 32) var form: String? = null,
    @Column(name = "reps") var reps: Int? = null,
    @Column(name = "rep_meters") var repMeters: Double? = null,
    @Column(name = "rep_seconds") var repSeconds: Int? = null,
    @Column(name = "recovery_seconds") var recoverySeconds: Int? = null,
    @Column(name = "pace_fast_seconds_per_km") var paceFastSecondsPerKm: Double? = null,
    @Column(name = "pace_slow_seconds_per_km") var paceSlowSecondsPerKm: Double? = null,
    @Column(name = "steps", length = 700) var steps: String? = null,
    @Column(name = "block_repeat") var blockRepeat: Int? = null,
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

    override fun upsert(plan: PlannedSession): PlannedSession {
        val entity = jpa.findByPlanDate(plan.date) ?: PlannedSessionEntity(planDate = plan.date)
        val rest = plan.kind.isRest
        entity.kind = plan.kind.name
        entity.distanceKm = if (rest) null else plan.distanceKm
        entity.note = plan.note?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        entity.form = if (rest) null else plan.form?.name
        // The single-step columns of the first version are only read (see toPlan), never written again.
        entity.reps = null
        entity.repMeters = null
        entity.repSeconds = null
        entity.recoverySeconds = null
        entity.steps = if (rest) null else PlannedSteps.encode(plan.steps)
        entity.blockRepeat = if (rest || plan.steps.isEmpty()) null else plan.blockRepeat
        entity.targetPaceSecondsPerKm = if (rest) null else plan.targetPaceSecondsPerKm
        entity.paceFastSecondsPerKm = if (rest) null else plan.paceFastSecondsPerKm
        entity.paceSlowSecondsPerKm = if (rest) null else plan.paceSlowSecondsPerKm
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
        form = PlannedForm.parse(form, PlannedKind.parse(kind)),
        paceFastSecondsPerKm = paceFastSecondsPerKm,
        paceSlowSecondsPerKm = paceSlowSecondsPerKm,
        steps = PlannedSteps.decode(steps).ifEmpty {
            val r = reps
            val m = repMeters
            if (r != null && m != null) {
                listOf(PlannedStep(r, m, paceFastSecondsPerKm, paceSlowSecondsPerKm, recoverySeconds))
            } else emptyList()
        },
        blockRepeat = blockRepeat ?: 1,
    )
}
