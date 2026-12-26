package org.realisticworldgen.client.clouds.style.a;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.GpuOutOfMemoryException;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class CloudCoverageLeaseTests {
    private static class Fake extends CoverageLease<Object> {
        int created, installed, destroyed;
        boolean failNew,failInit;
        Object allocation;
        @Override Object create() {
            assertNull(allocation, "allocating over a live target");
            if(failNew)throw new GpuOutOfMemoryException("simulated");
            created++;
            return allocation = new Object();
        }
        @Override void initialize(Object t,int w,int h) {
            assertSame(t,target());
            if(failInit)throw new GpuOutOfMemoryException("partial texture pair");
            installed++;
        }
        @Override void dispose(Object t) {
            assertSame(allocation,t,"double disposal");
            assertNull(target());
            allocation=null;destroyed++;
        }
        boolean visit(Object key,int w,int h,boolean work) {
            boolean ok=begin(key,w,h,work);
            endLease();
            return ok;
        }
        void warm(Object key){
            assertFalse(visit(key,1440,840,true));
            assertFalse(visit(key,1440,840,true));
            assertTrue(visit(key,1440,840,true));
        }
    }
    @Test void onePairForSteadyUseThenOffAndReenabled() {
        Fake f=new Fake(); Object key=new Object();
        f.warm(key);
        for(int i=0;i<10000;i++)assertTrue(f.visit(key,1440,840,true));
        assertEquals(1,f.created);
        f.endLease(); // Clouds Off never prepared another frame
        assertEquals(1,f.destroyed);
        assertNull(f.target());
        f.endLease();
        f.warm(key);
        assertEquals(2,f.created);
        f.closeLease();f.closeLease();
        assertEquals(2,f.destroyed);
        for(int i=0;i<12;i++)assertFalse(f.visit(key,1440,840,true));
    }
    @Test void dragDropsOldImmediatelyAndSettlesBeforeReallocating() {
        Fake f=new Fake();Object key=new Object();
        f.warm(key);
        for(int i=0;i<480;i++){
            assertFalse(f.visit(key,1600+i,900,true));
            assertNull(f.target());
        }
        assertEquals(1,f.destroyed);assertEquals(1,f.created);
        f.warm(key);
        assertEquals(2,f.created);
        Object differentScene=new Object();
        f.warm(differentScene);
        assertEquals(2,f.destroyed);assertEquals(3,f.created);
        f.closeLease();f.closeLease();
        assertEquals(3,f.destroyed);
    }
    @Test void transientIdleDoesNotThrashAndPersistentIdleReleases() {
        Fake f=new Fake();Object key=new Object();
        for(int i=0;i<80;i++)assertFalse(f.visit(key,1440,840,false));
        assertEquals(0,f.created);
        assertTrue(f.visit(key,1440,840,true));
        for(int i=0;i<59;i++)assertFalse(f.visit(key,1440,840,false));
        assertNotNull(f.target());assertTrue(f.visit(key,1440,840,true));
        assertEquals(1,f.created);
        for(int i=0;i<60;i++)assertFalse(f.visit(key,1440,840,false));
        assertEquals(1,f.destroyed);
        assertFalse(f.visit(null,1440,840,true));assertFalse(f.visit(key,0,840,true));
        assertFalse(f.visit(key,-1,-1,true));assertNull(f.target());
    }
    @Test void allocationFailuresReleasePartialTargetsAndNeverRetryEveryFrame() {
        for(boolean early:new boolean[]{true,false}){
            Fake f=new Fake();Object key=new Object();
            f.failNew=early;f.failInit=!early;
            assertThrows(GpuOutOfMemoryException.class,()->f.warm(key));
            assertTrue(f.disabled());assertNull(f.target());assertNull(f.allocation);
            assertEquals(early?0:1,f.destroyed);
            for(int i=0;i<20;i++)assertFalse(f.visit(key,1440,840,true));
            assertEquals(early?0:1,f.created);
        }
    }
    @Test void boundFailureReleasesAfterPassAndInvalidatesImmediately() {
        Fake f=new Fake();Object key=new Object();f.warm(key);
        assertTrue(f.begin(key,1440,840,true));
        f.failLease();
        assertFalse(f.matches(key,1440,840));
        assertNotNull(f.target());assertEquals(0,f.destroyed);
        f.endLease();assertNull(f.target());assertEquals(1,f.destroyed);
        f.closeLease();assertEquals(1,f.destroyed);
    }
    @Test void onlyActiveNativeFancyMayUseIt() {
        for (var type:DeviceType.values()) for (var status:CloudStatus.values())
        for(boolean active:new boolean[]{true,false}) for(boolean custom:new boolean[]{true,false})
        for(String api:new String[]{"Vulkan","OpenGL","Other",null}) {
            boolean wanted=type==DeviceType.DISCRETE && status==CloudStatus.FANCY && active && !custom && "Vulkan".equals(api);
            assertEquals(wanted,SmoothCloudTransitions.supported(api,type,status,active,custom));
        }
    }
    @SuppressWarnings("unchecked")
    private static <T>T mock(Class<T> t,Function<String,Object> result){
        return (T)Proxy.newProxyInstance(t.getClassLoader(),new Class<?>[]{t},(proxy,method,args)->result.apply(method.getName()));
    }
    @Test void rejectsAbsentMismatchedOrClosedAttachments() {
        assertFalse(SmoothCloudTransitions.valid(null,1440,840,GpuFormat.RGBA8_UNORM));
        for(int i=0;i<8;i++){
            int state=i;
            var texture=mock(GpuTexture.class,n->switch(n){
                case "getFormat"->state==1?GpuFormat.D32_FLOAT:GpuFormat.RGBA8_UNORM;
                case "isClosed"->state==2;
                default->throw new AssertionError(n);
            });
            var view=mock(GpuTextureView.class,n->switch(n){
                case "isClosed"->state==3;
                case "baseMipLevel"->state==4?1:0;
                case "getWidth"->state==5?1280:1440;
                case "getHeight"->state==6?720:840;
                case "texture"->state==7?null:texture;
                default->throw new AssertionError(n);
            });
            assertEquals(state==0,SmoothCloudTransitions.valid(view,1440,840,GpuFormat.RGBA8_UNORM));
        }
    }
    @Test void rejectsCustomPassAndSecondarySubpass() {
        assertFalse(SmoothCloudTransitions.compatiblePass(null));
        for(int i=0;i<3;i++){
            int state=i;
            var pass=mock(RenderPass.class,n->switch(n){
                case "layout"->state==1?RenderPassLayouts.OIT:RenderPassLayouts.COLOR_DEPTH;
                case "activeSubpass"->state==2?RenderPassLayouts.OIT.subpass(0):RenderPassLayouts.COLOR_DEPTH.subpass(0);
                default->throw new AssertionError(n);
            });
            assertEquals(state==0,SmoothCloudTransitions.compatiblePass(pass));
        }
    }
}
