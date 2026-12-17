package org.realisticworldgen.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.client.AtmospherePrecipitation;
import org.realisticworldgen.client.LocalWeatherView;
import org.realisticworldgen.client.RainColumnWind;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Iterator;
import java.util.List;

/** Uses the server's local rain intensity for vanilla columns; wind-driven local snow is drawn separately. */
@Mixin(WeatherEffectRenderer.class)
public class LocalPrecipitationMixin {
    @Unique private List<WeatherEffectRenderer.ColumnInstance> realistic_worldgen$rainColumns=List.of();
    @Unique private RainColumnWind.Wind realistic_worldgen$rainWind;
    @Unique private WeatherEffectRenderer.ColumnInstance realistic_worldgen$column;
    @Unique private boolean realistic_worldgen$shearRain;
    /** P2-7. The bottom of the column being built and the cloud-base ceiling of this extraction (NaN: vanilla's own top). */
    @Unique private int realistic_worldgen$columnBottom;
    @Unique private double realistic_worldgen$ceiling=Double.NaN;

    @Inject(method="extractRenderState(Lnet/minecraft/client/multiplayer/ClientLevel;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/state/level/WeatherRenderState;)V",
        at=@At("HEAD"),cancellable=true)
    private void realistic_worldgen$dry(ClientLevel level,float partialTick,Vec3 camera,
                                         WeatherRenderState weather,CallbackInfo info) {
        RainColumnWind.capture(level,weather);
        if(!LocalWeatherView.suppressesVanillaPrecipitation(level))return;
        weather.reset();
        info.cancel();
    }

    @Redirect(method="extractRenderState(Lnet/minecraft/client/multiplayer/ClientLevel;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/state/level/WeatherRenderState;)V",
        at=@At(value="INVOKE",target="Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float realistic_worldgen$localRainLevel(ClientLevel level,float partialTick) {
        return AtmospherePrecipitation.columnRain(level,LocalWeatherView.rainIntensity(level,level.getRainLevel(partialTick)));
    }

    /** Vanilla's column bottom, {@code Math.max(cameraY - radius, ground)} (ordinal 0 of the three), remembered for the top. */
    @Redirect(method="extractRenderState(Lnet/minecraft/client/multiplayer/ClientLevel;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/state/level/WeatherRenderState;)V",
        at=@At(value="INVOKE",target="Ljava/lang/Math;max(II)I",ordinal=0))
    private int realistic_worldgen$columnBottom(int a,int b) {
        realistic_worldgen$ceiling=AtmospherePrecipitation.columnCeiling();
        realistic_worldgen$columnBottom=Math.max(a,b);
        return realistic_worldgen$columnBottom;
    }

    /** Vanilla's column top, {@code Math.max(cameraY + radius, ground)} (ordinal 1): cut at the cloud base in atmosphere authority. */
    @Redirect(method="extractRenderState(Lnet/minecraft/client/multiplayer/ClientLevel;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/state/level/WeatherRenderState;)V",
        at=@At(value="INVOKE",target="Ljava/lang/Math;max(II)I",ordinal=1))
    private int realistic_worldgen$columnTop(int a,int b) {
        return AtmospherePrecipitation.columnTopOf(a,b,realistic_worldgen$columnBottom,realistic_worldgen$ceiling);
    }

    @Redirect(method="extractRenderState(Lnet/minecraft/client/multiplayer/ClientLevel;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/state/level/WeatherRenderState;)V",
        at=@At(value="INVOKE",target="Lnet/minecraft/client/multiplayer/ClientLevel;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
    private Biome.Precipitation realistic_worldgen$localRainInDryBiomes(ClientLevel level,BlockPos pos) {
        return LocalWeatherView.precipitationAt(level,level.getPrecipitationAt(pos));
    }

    @Inject(method="extractRenderState(Lnet/minecraft/client/multiplayer/ClientLevel;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/state/level/WeatherRenderState;)V",
        at=@At("RETURN"))
    private void realistic_worldgen$rainPhase(ClientLevel level,float partialTick,Vec3 camera,
                                               WeatherRenderState weather,CallbackInfo info) {
        if(!LocalWeatherView.hasAuthoritativeSample(level))return;
        if(weather.intensity<=0) {weather.reset();return;}
        // The local sample owns rain/snow phase. Biome temperature is an annual proxy and can disagree with today's
        // modeled phase, so every generated vanilla precipitation column is rain here; local snow has separate flakes.
        weather.rainColumns.addAll(weather.snowColumns);
        weather.snowColumns.clear();
    }

    @Inject(method="prepare(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/state/level/WeatherRenderState;)V",
        at=@At("HEAD"))
    private void realistic_worldgen$windState(Vec3 camera,WeatherRenderState weather,CallbackInfo info) {
        realistic_worldgen$rainColumns=weather.rainColumns;
        realistic_worldgen$rainWind=RainColumnWind.take(weather);
    }

    @Inject(method="prepareInstances(Lcom/mojang/blaze3d/vertex/VertexConsumer;Ljava/util/List;Lnet/minecraft/world/phys/Vec3;FIF)V",
        at=@At("HEAD"))
    private void realistic_worldgen$whichPrecipitation(VertexConsumer vertices,
            List<WeatherEffectRenderer.ColumnInstance> columns,Vec3 camera,float opacity,int radius,float intensity,
            CallbackInfo info) {
        realistic_worldgen$shearRain=columns==realistic_worldgen$rainColumns&&realistic_worldgen$rainWind!=null;
        realistic_worldgen$column=null;
    }

    /** Captures vanilla's current record; its world top and bottom survive camera translation unlike vertex y. */
    @Redirect(method="prepareInstances(Lcom/mojang/blaze3d/vertex/VertexConsumer;Ljava/util/List;Lnet/minecraft/world/phys/Vec3;FIF)V",
        at=@At(value="INVOKE",target="Ljava/util/Iterator;next()Ljava/lang/Object;"))
    private Object realistic_worldgen$currentColumn(Iterator<?> columns) {
        Object next=columns.next();
        realistic_worldgen$column=next instanceof WeatherEffectRenderer.ColumnInstance column?column:null;
        return next;
    }

    @Redirect(method="prepareInstances(Lcom/mojang/blaze3d/vertex/VertexConsumer;Ljava/util/List;Lnet/minecraft/world/phys/Vec3;FIF)V",
        at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/vertex/VertexConsumer;addVertex(FFF)Lcom/mojang/blaze3d/vertex/VertexConsumer;",ordinal=0))
    private VertexConsumer realistic_worldgen$windRainTopLeft(VertexConsumer vertices,float x,float y,float z) {
        return realistic_worldgen$windRainTop(vertices,x,y,z);
    }

    @Redirect(method="prepareInstances(Lcom/mojang/blaze3d/vertex/VertexConsumer;Ljava/util/List;Lnet/minecraft/world/phys/Vec3;FIF)V",
        at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/vertex/VertexConsumer;addVertex(FFF)Lcom/mojang/blaze3d/vertex/VertexConsumer;",ordinal=1))
    private VertexConsumer realistic_worldgen$windRainTopRight(VertexConsumer vertices,float x,float y,float z) {
        return realistic_worldgen$windRainTop(vertices,x,y,z);
    }

    @Unique private VertexConsumer realistic_worldgen$windRainTop(VertexConsumer vertices,float x,float y,float z) {
        if(!realistic_worldgen$shearRain||realistic_worldgen$column==null)return vertices.addVertex(x,y,z);
        var offset=RainColumnWind.top(realistic_worldgen$rainWind.x(),realistic_worldgen$rainWind.z(),
            realistic_worldgen$column.topY(),realistic_worldgen$column.bottomY(),AtmospherePrecipitation.atmosphereRain());
        return vertices.addVertex(x+offset.x(),y,z+offset.z());
    }
}
