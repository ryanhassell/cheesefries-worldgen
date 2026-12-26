package org.realisticworldgen.client.clouds.style.a;
import net.minecraft.client.CloudStatus;
import org.realisticworldgen.client.clouds.CloudOptions.TransitionStatus;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SmoothCloudTransitionTests {
    @Test void controlsOnlyAllowNewOptInsWhenUsable() {
        for (var state:TransitionStatus.values()){
            assertTrue(state.editable(true), "an existing preference can always be turned off");
            assertEquals(state==TransitionStatus.READY,state.editable(false));
        }
    }
    @Test void fancyChosenAOnly() {
        for (CloudStatus status:CloudStatus.values()) for (CloudStyle style:CloudStyle.values())
        for (boolean oit:new boolean[]{true,false}) {
            var actual=SmoothCloudTransitions.settings(status,style==CloudStyle.VANILLA_EVOLVED,oit);
            var expected=status!=CloudStatus.FANCY?TransitionStatus.FANCY:
                    style!=CloudStyle.VANILLA_EVOLVED?TransitionStatus.STYLE:
                    oit?TransitionStatus.TRANSPARENCY:TransitionStatus.READY;
            assertEquals(expected,actual);
        }
    }
    @Test void constructorFailuresDoNotBreakStyleA() {
        assertNull(StyleABackend.tryCoverage(()->{throw new IllegalStateException("simulated");}));
        assertNull(StyleABackend.tryCoverage(()->{throw new NoClassDefFoundError("simulated");}));
        var work=StyleABackend.tryCoverage(SmoothCloudTransitions::new);
        assertNotNull(work);
        assertNull(work.target());
        work.close();work.close();
        assertTrue(work.disabled());
        assertNull(work.target());
    }
}
