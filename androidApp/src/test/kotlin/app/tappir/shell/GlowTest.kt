package app.tappir.shell

import app.tappir.core.contract.AgentState
import app.tappir.core.contract.Ending
import app.tappir.core.contract.Phase
import kotlin.test.Test
import kotlin.test.assertEquals

class GlowTest {
    private fun of(phase: Phase, ending: Ending? = null) = glowOf(AgentState(phase, ending = ending))

    @Test fun itShinesWhileTappirHasThePhone() {
        for (phase in listOf(Phase.Thinking, Phase.Acting, Phase.Checking)) assertEquals(GlowMood.Working, of(phase))
    }

    @Test fun itSaysWhenTheOwnerIsNeeded() {
        for (phase in listOf(Phase.Asking, Phase.HandedOver, Phase.Paused)) assertEquals(GlowMood.Waiting, of(phase))
    }

    @Test fun greenIsOnlyForWhatIsReallyDone() {
        assertEquals(GlowMood.Done, of(Phase.Finished, Ending.Done("")))
        assertEquals(null, of(Phase.Finished, Ending.Done("", certain = false)))
        assertEquals(null, of(Phase.Finished, Ending.NotDone("")))
        assertEquals(null, of(Phase.Finished, Ending.Stopped("")))
        assertEquals(null, of(Phase.Idle))
    }

    @Test fun aVoiceComesFirst() {
        assertEquals(GlowMood.Listening, glowOf(AgentState(), hearing = true))
        assertEquals(GlowMood.Listening, glowOf(AgentState(Phase.Acting), hearing = true))
    }
}
