package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;

/** Additional climate envelopes use native quantized coordinates, registry holders and stable IDs. */
public record BiomeRule(String id,Holder<Biome> biome,Climate.ParameterPoint parameters,int priority,double weight) {
    public static final Codec<BiomeRule> CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.STRING.fieldOf("id").forGetter(BiomeRule::id),
            Biome.CODEC.fieldOf("biome").forGetter(BiomeRule::biome),
            Climate.ParameterPoint.CODEC.fieldOf("parameters").forGetter(BiomeRule::parameters),
            Codec.intRange(-1000,1000).optionalFieldOf("priority",0).forGetter(BiomeRule::priority),
            Codec.doubleRange(.000001,1000000).optionalFieldOf("weight",1.0).forGetter(BiomeRule::weight)
    ).apply(i,BiomeRule::new));
    public BiomeRule {
        if(id==null||!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) throw new IllegalArgumentException("Biome rule needs a namespaced id: "+id);
        if(!Double.isFinite(weight)||weight<=0) throw new IllegalArgumentException("Biome weight must be finite and positive: "+id);
    }
    public boolean matches(Climate.TargetPoint t) {
        return parameters.temperature().distance(t.temperature())==0&&parameters.humidity().distance(t.humidity())==0&&
                parameters.continentalness().distance(t.continentalness())==0&&parameters.erosion().distance(t.erosion())==0&&
                parameters.depth().distance(t.depth())==0&&parameters.weirdness().distance(t.weirdness())==0;
    }
}
