package org.realisticworldgen.client;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.surf.RapidVoice;

import static org.junit.jupiter.api.Assertions.*;

class WaterVoiceTransitionTests {
    private static WaterVoice playing(WaterVoices.Source source) {
        var event=SoundEvent.createVariableRangeEvent(
                Identifier.fromNamespaceAndPath("realistic_worldgen",source.sound()));
        var voice=new WaterVoice(event,source.x(),source.y(),source.z(),source.pitch(),RandomSource.create(7));
        advance(voice,source,30);
        assertFalse(voice.gone());
        return voice;
    }

    private static void advance(WaterVoice voice,WaterVoices.Source source,int ticks) {
        for(int i=0;i<ticks;i++) {
            voice.follow(source);
            voice.ramp();
        }
    }

    @Test void sameReachNeedsANewClipOnApproach() {
        var reach=new RapidVoice(8,0,70,0,.07,4,.8);
        var s=new Air.State();
        s.y=70;
        s.x=38;
        var far=WaterVoices.survey(reach,s).bid();
        var voice=playing(far);
        s.x=29;
        var near=WaterVoices.survey(reach,s).bid();
        assertEquals(far.key(),near.key());
        assertNotEquals(far.sound(),near.sound());
        advance(voice,near,6);
        assertFalse(voice.gone(),"fade before giving back the stream");
        advance(voice,near,WaterVoices.RAPID_GATE-6);
        assertTrue(voice.gone(),"allow the next bid to start the near loop");
    }

    @Test void aDiveCanReverseDuringTheFade() {
        var rush=new WaterVoices.Source("fall@1","water.fall.rush",1,70,0,.5f,1);
        var pool=new WaterVoices.Source("fall@1","water.fall.under",1,70,0,.6f,1);
        var voice=playing(rush);
        for(int i=0;i<60;i++) advance(voice,i%2==0?pool:rush,1);
        advance(voice,pool,8);
        advance(voice,rush,40);
        assertFalse(voice.gone());
        advance(voice,pool,30);
        assertTrue(voice.gone());
    }

    @Test void oneMixedBeachSurveyCannotRestartTheLoop() {
        var beach=new WaterVoices.Source("surf","water.surf.break",1,64,1,.12f,1);
        var cliff=new WaterVoices.Source("surf","water.surf.cliff",2,64,1,.12f,1);
        var voice=playing(beach);
        advance(voice,cliff,WaterVoices.SURF_GATE);
        advance(voice,beach,WaterVoices.SURF_GATE);
        assertFalse(voice.gone());
        advance(voice,cliff,2*WaterVoices.SURF_GATE);
        assertTrue(voice.gone());
    }
}
