package au.datacube.app.data.rag

import org.junit.Assert.assertEquals
import org.junit.Test

class AuCallVisualRoutingTest {
    @Test fun explicitCallTagsSelectNativeVisualsAndSupportedMotion() {
        assertEquals(AuVisualPlan.Kind.FLOW, AuVisualPlan.select("Explain the water cycle @call:flow").kind)
        assertEquals(AuVisualPlan.Kind.TREE, AuVisualPlan.select("Explain cell types @call:tree").kind)
        assertEquals(AuVisualPlan.Kind.MAP, AuVisualPlan.select("Explain this topic @call:map").kind)
        assertEquals(AuVisualPlan.Kind.SKETCH, AuVisualPlan.select("Explain this topic @call:sketch").kind)
        assertEquals(AuVisualPlan.Kind.FORMULA, AuVisualPlan.select("Explain this topic @call:formula").kind)
        assertEquals(AuVisualPlan.Kind.TIMELINE, AuVisualPlan.select("Explain this topic @call:timeline").kind)
        assertEquals(AuVisualPlan.Kind.PEOPLE, AuVisualPlan.select("Explain this topic @call:people").kind)
        assertEquals(AuSimulationKind.PENDULUM, AuVisualPlan.select("Explain simple pendulum motion @call:motion").simulation)
        assertEquals(AuTeachingPolicy.Visual.AUTO, AuTeachingPolicy.plan("Explain a process @call:auto").visual)
    }
}
