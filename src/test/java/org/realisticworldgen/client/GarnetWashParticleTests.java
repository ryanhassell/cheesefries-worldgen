package org.realisticworldgen.client;

import java.lang.reflect.Proxy;
import java.util.List;
import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GarnetWashParticleTests {
    @Test void onlyAnExposedSandBedUnderWaterCanKeepTheGrains() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var sand=Blocks.SAND.defaultBlockState();
        var water=Blocks.WATER.defaultBlockState();
        assertTrue(GarnetWashParticle.exposed(sand,water));
        for(var block:List.of(Blocks.RED_SAND,Blocks.GRAVEL,Blocks.AIR))
            assertFalse(GarnetWashParticle.exposed(block.defaultBlockState(),water));
        for(var block:List.of(Blocks.AIR,Blocks.STONE,Blocks.SEAGRASS))
            assertFalse(GarnetWashParticle.exposed(sand,block.defaultBlockState()));
    }

    @Test void oneFlatPatchInsideTheBlockFadesOnce() {
        var sprites=(FabricSpriteSet)Proxy.newProxyInstance(FabricSpriteSet.class.getClassLoader(),
                new Class<?>[]{FabricSpriteSet.class},(proxy,method,args)->null);
        var p=(GarnetWashParticle)GarnetWashParticle.provider(sprites)
                .createParticle(null,null,-5727.5,63+1.0/128,4620.5,0,0,0,null);
        var rotation=new Quaternionf();
        p.getFacingCameraMode().setRotation(rotation,null,.5F);
        assertEquals(1,rotation.transform(new Vector3f(0,0,1)).y,1e-6);
        assertTrue(p.getQuadSize(0)>0&&p.getQuadSize(0)<.5F);
        var box=p.getBoundingBox();
        assertTrue(box.minX>-5728&&box.maxX<-5727&&box.minZ>4620&&box.maxZ<4621);
        assertTrue(box.minY>63&&box.minY<63.02);
        assertEquals(32,p.getLifetime());
        float last=0;
        boolean fading=false;
        for(int tick=0;tick<=p.getLifetime();tick++) {
            float a=GarnetWashParticle.opacity(tick);
            assertTrue(a>=0&&a<=1&&Math.abs(a-last)<.16F);
            if(a<last) fading=true;
            if(fading) assertTrue(a<=last);
            last=a;
        }
        assertTrue(GarnetWashParticle.opacity(12)>.8F);
        assertEquals(0,last);
    }
}
