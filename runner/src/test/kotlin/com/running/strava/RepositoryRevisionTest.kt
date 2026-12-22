package com.running.strava

import com.fasterxml.jackson.databind.ObjectMapper
import com.running.analysis.DataRevision
import com.running.strava.db.ActivityRepositoryImpl
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.tenant.TenantContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.context.annotation.Import
import java.time.ZonedDateTime

/** IMP-01: every write through the real activity repository bumps the per-tenant data revision. */
@DataJpaTest(properties = ["spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"])
@Import(ActivityRepositoryImpl::class, ObjectMapper::class, DataRevision::class)
class RepositoryRevisionTest @Autowired constructor(
    private val repo: ActivityRepositoryImpl,
    private val revision: DataRevision,
) {
    private fun activity(id: Long) = com.running.analysis.Fixtures.run(
        id, ZonedDateTime.parse("2026-12-19T10:00:00Z"), 8000.0, 2400,
    )

    @Test
    fun `save, saveAll, saveStreams, saveLaps and terrain updates bump the revision`() {
        val before = revision.current()
        repo.save(activity(1))
        assertEquals(before + 1, revision.current())

        repo.saveAll(listOf(activity(2), activity(3)))
        assertEquals(before + 2, revision.current())

        repo.saveStreams(1, ActivityStream(null, null, null, null, null, null, null, null, null))
        assertEquals(before + 3, revision.current())

        repo.saveLaps(1, emptyList<Lap>())
        assertEquals(before + 4, revision.current())

        repo.updateTerrain(1, null, null, null, null, false)
        assertEquals(before + 5, revision.current())
    }

    @Test
    fun `a bump is scoped to the current tenant`() {
        val ownerBefore = TenantContext.asTenant("wout") { revision.current() }
        val annaBefore = TenantContext.asTenant("anna") { revision.current() }
        TenantContext.asTenant("wout") { repo.save(activity(10)) }
        assertEquals(ownerBefore + 1, TenantContext.asTenant("wout") { revision.current() })
        assertEquals(annaBefore, TenantContext.asTenant("anna") { revision.current() })
    }
}
