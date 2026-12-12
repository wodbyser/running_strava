package com.running.race

import java.time.LocalDate

/** Storage of race goals (design P5-5). The adapter lives in the runner module. */
interface RaceGoalRepository {
    fun findAll(): List<RaceGoal>
    fun save(distanceMeters: Double, date: LocalDate, targetSeconds: Int?, name: String?): RaceGoal

    /** Changes a goal in place and keeps the day it was entered. Null when the id does not exist. */
    fun update(id: Long, distanceMeters: Double, date: LocalDate, targetSeconds: Int?, name: String?): RaceGoal?
    fun delete(id: Long)
}
