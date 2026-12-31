package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LocalParamsTest {

    @Test
    fun contextAndOutputBoundsValidateEdgesAndRejectIllegalValues() {
        assertNull(LocalParamBounds.validateContext(4096))
        assertNull(LocalParamBounds.validateContext(131072))
        assertNotNull(LocalParamBounds.validateContext(4095))
        assertNotNull(LocalParamBounds.validateContext(0))

        assertNull(LocalParamBounds.validateMaxTokens(64))
        assertNull(LocalParamBounds.validateMaxTokens(4096))
        assertNotNull(LocalParamBounds.validateMaxTokens(63))
        assertNotNull(LocalParamBounds.validateMaxTokens(4097))
    }

    @Test
    fun engineParameterValidatorsCoverBounds() {
        assertNull(LocalParamBounds.validateThreads(1))
        assertNull(LocalParamBounds.validateThreads(8))
        assertNotNull(LocalParamBounds.validateThreads(0))
        assertNotNull(LocalParamBounds.validateThreads(9))

        assertNull(LocalParamBounds.validateNBatch(64))
        assertNull(LocalParamBounds.validateNBatch(8192))
        assertNotNull(LocalParamBounds.validateNBatch(63))
        assertNull(LocalParamBounds.validateNUBatch(32))
        assertNull(LocalParamBounds.validateNUBatch(4096))
        assertNotNull(LocalParamBounds.validateNUBatch(31))
        assertNull(LocalParamBounds.validateBatchPair(2048, 512))
        assertNotNull(LocalParamBounds.validateBatchPair(1024, 2048))

        assertNull(LocalParamBounds.validateNGpuLayers(-1))
        assertNull(LocalParamBounds.validateNGpuLayers(0))
        assertNull(LocalParamBounds.validateNGpuLayers(256))
        assertNotNull(LocalParamBounds.validateNGpuLayers(-2))
        assertNotNull(LocalParamBounds.validateNGpuLayers(257))

        assertNull(LocalParamBounds.validateNSeqMax(1))
        assertNull(LocalParamBounds.validateNSeqMax(4))
        assertNotNull(LocalParamBounds.validateNSeqMax(0))
        assertNotNull(LocalParamBounds.validateNSeqMax(5))

        assertNull(LocalParamBounds.validateMaxToolRounds(1))
        assertNull(LocalParamBounds.validateMaxToolRounds(8))
        assertNotNull(LocalParamBounds.validateMaxToolRounds(0))
        assertNotNull(LocalParamBounds.validateMaxToolRounds(9))

        assertNull(LocalParamBounds.validateToolCompactCap(0))
        assertNull(LocalParamBounds.validateToolCompactCap(128))
        assertNull(LocalParamBounds.validateToolCompactCap(2048))
        assertNotNull(LocalParamBounds.validateToolCompactCap(127))
        assertNotNull(LocalParamBounds.validateToolCompactCap(2049))
    }

    @Test
    fun samplingBoundsRejectNonFiniteAndOutOfRangeValues() {
        assertNull(LocalParamBounds.validateTemperature(0f))
        assertNull(LocalParamBounds.validateTemperature(2f))
        assertNotNull(LocalParamBounds.validateTemperature(-0.1f))
        assertNotNull(LocalParamBounds.validateTemperature(2.1f))
        assertNotNull(LocalParamBounds.validateTemperature(Float.NaN))
        assertNotNull(LocalParamBounds.validateTemperature(Float.POSITIVE_INFINITY))

        assertNull(LocalParamBounds.validateTopP(0.01f))
        assertNull(LocalParamBounds.validateTopP(1f))
        assertNotNull(LocalParamBounds.validateTopP(0f))
        assertNotNull(LocalParamBounds.validateTopP(Float.NaN))

        assertNull(LocalParamBounds.validateTopK(0))
        assertNull(LocalParamBounds.validateTopK(256))
        assertNotNull(LocalParamBounds.validateTopK(-1))
        assertNotNull(LocalParamBounds.validateTopK(257))

        assertNull(LocalParamBounds.validateMinP(0f))
        assertNull(LocalParamBounds.validateMinP(1f))
        assertNotNull(LocalParamBounds.validateMinP(1.01f))

        assertNull(LocalParamBounds.validateRepetitionPenalty(0.5f))
        assertNull(LocalParamBounds.validateRepetitionPenalty(2f))
        assertNotNull(LocalParamBounds.validateRepetitionPenalty(0.49f))
        assertNull(LocalParamBounds.validatePresencePenalty(0f))
        assertNull(LocalParamBounds.validateFrequencyPenalty(2f))
        assertNotNull(LocalParamBounds.validateFrequencyPenalty(-0.01f))

        assertNull(LocalParamBounds.validateSeed(0))
        assertNull(LocalParamBounds.validateSeed(Int.MAX_VALUE))
        assertNotNull(LocalParamBounds.validateSeed(-1))
    }

    @Test
    fun formatParamFloatProducesStableEditableText() {
        assertEquals("0.6", formatParamFloat(0.6f))
        assertEquals("1", formatParamFloat(1.0f))
        assertEquals("0.95", formatParamFloat(0.95f))
        assertEquals("", formatParamFloat(Float.NaN))
        assertEquals("", formatParamFloat(Float.POSITIVE_INFINITY))
    }
}
