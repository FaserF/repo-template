// SPDX-License-Identifier: MIT
package de.faserf.automation

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationVariablesAndFlowTest {
    @Test
    fun variableInterpolationAndMathWork() {
        val store = AutomationVariableStore(InMemoryAutomationStore())
        store.set("USER", "Alex")
        store.set("COUNT", "4")
        assertEquals("Hello Alex (4)", store.interpolate("Hello %USER (%COUNT)"))
        assertEquals("10", store.evalMath("%COUNT + 6"))
        assertEquals("NaN", store.evalMath("5 / 0"))
        assertEquals("42", AutomationVariableStore.extractRegex("val=42ms", "val=(\\d+)", 1))
        assertEquals("on", AutomationVariableStore.extractJsonPath("""{"state":"on","nested":{"x":[1,2]}}""", "$.state"))
        assertEquals("2", AutomationVariableStore.extractJsonPath("""{"nested":{"x":[1,2]}}""", "$.nested.x[1]"))
        assertNull(AutomationVariableStore.extractJsonPath("""{"a":1}""", "$.missing"))
    }

    @Test
    fun controlFlowIfForStopAndSubtaskExecuteCorrectly() = runTest {
        val notices = mutableListOf<String>()
        val kv = InMemoryAutomationStore()
        val engine = AutomationEngine(
            scope = this,
            executor = AutomationActionExecutor { _, action ->
                if (action is ActionSpec.LocalOrTvNotice) {
                    notices.add(action.message)
                    ActionStepResult("notice", true, action.message)
                } else {
                    ActionStepResult("noop", true)
                }
            },
            ruleStore = AutomationRuleStore(kv),
            variables = AutomationVariableStore(kv),
        )
        val subRule = AutomationRule(
            id = "sub_greet",
            name = "Sub Greet",
            actions = listOf(ActionSpec.LocalOrTvNotice("sub-ok")),
        )
        val mainRule = AutomationRule(
            id = "main_flow",
            name = "Main Flow",
            enabled = true,
            triggers = listOf(TriggerSpec.QuickTileTapped(1)),
            actions = listOf(
                ActionSpec.SetVariable("LVL", "15"),
                ActionSpec.IfBranch(
                    leftExpr = "%LVL",
                    operator = CompareOperator.LESS_THAN,
                    rightExpr = "20",
                    thenActions = listOf(
                        ActionSpec.LocalOrTvNotice("low"),
                        ActionSpec.ForLoop("a,b", "ITEM", listOf(ActionSpec.LocalOrTvNotice("loop"))),
                        ActionSpec.PerformSubTask("sub_greet"),
                        ActionSpec.StopTask("done"),
                    ),
                ),
                ActionSpec.LocalOrTvNotice("should-not-run"),
            ),
        )
        engine.setRules(listOf(subRule, mainRule))
        val runs = engine.evaluate(AutomationEvent(quickTileSlot = 1, batteryPercent = 15))
        assertEquals(1, runs.size)
        assertEquals(listOf("low", "loop", "loop", "sub-ok"), notices)

        // Verify full JSON persistence roundtrip preserves triggers & actions
        val reloaded = AutomationRuleStore(kv).load()
        assertEquals(2, reloaded.size)
        val reloadedMain = reloaded.first { it.id == "main_flow" }
        assertTrue(reloadedMain.triggers.first() is TriggerSpec.QuickTileTapped)
        assertEquals(3, reloadedMain.actions.size)
    }

    @Test
    fun cronAndNewTriggersMatchEvents() = runTest {
        val hit = mutableListOf<String>()
        val engine = AutomationEngine(
            scope = this,
            executor = AutomationActionExecutor { rule, _ ->
                hit.add(rule.id)
                ActionStepResult("ok", true)
            },
        )
        engine.setRules(
            listOf(
                AutomationRule(
                    id = "cron_1",
                    name = "Morning",
                    enabled = true,
                    triggers = listOf(TriggerSpec.TimeScheduleCron("07:30")),
                    actions = listOf(ActionSpec.LocalOrTvNotice("Good morning")),
                ),
                AutomationRule(
                    id = "shake_1",
                    name = "Shake Torch",
                    enabled = true,
                    triggers = listOf(TriggerSpec.SensorGesture(SensorGestureKind.SHAKE, 12f)),
                    actions = listOf(ActionSpec.TorchToggle(true)),
                ),
            ),
        )
        engine.evaluate(AutomationEvent(cronFiredExpression = "07:30"))
        engine.evaluate(AutomationEvent(sensorGesture = SensorGestureKind.SHAKE, sensorValue = 15f))
        assertEquals(listOf("cron_1", "shake_1"), hit)
    }
}
