package com.tritonterm.android.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalAppExitTest {
    @Test
    fun keepsOnlyUnseenExitsAfterLogsWereCleared() {
        val old = HistoricalAppExit(100, "old", emptyMap())
        val atClear = HistoricalAppExit(200, "at-clear", emptyMap())
        val alreadyRecorded = HistoricalAppExit(300, "seen", emptyMap())
        val new = HistoricalAppExit(400, "new", emptyMap())

        assertEquals(listOf(new), newHistoricalAppExits(listOf(old, atClear, alreadyRecorded, new), 200, setOf("seen")))
        assertEquals(emptyList<HistoricalAppExit>(), newHistoricalAppExits(listOf(new), 200, setOf("new")))
    }

    @Test
    fun recognizesClearBeforeUpgradeAndFiltersOlderImportedHistory() {
        val clear = """{"phase":"diagnostics_logs","status":"cleared","time":"2026-12-10T18:09:02.189450Z"}"""
        val cutoff = latestLogClearTime(sequenceOf("bad json", clear))
        assertEquals(1796926142189L, cutoff)
        val oldExit = """{"phase":"android_app_process_exit_history","status":"historical_exit","details":{"timestamp_ms":1796918874801}}"""
        val newExit = """{"phase":"android_app_process_exit_history","status":"historical_exit","details":{"timestamp_ms":1796926209931}}"""
        assertTrue(isHistoricalExitAtOrBefore(oldExit, cutoff))
        assertFalse(isHistoricalExitAtOrBefore(newExit, cutoff))
        assertFalse(isHistoricalExitAtOrBefore(clear, cutoff))
    }
}
