package org.realisticworldgen.client.clouds.gpu;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;

import java.nio.ByteBuffer;

/**
 * The std140 layout of the {@code CloudFrame} uniform block (CLOUD-RENDERER.md 2.1; {@code cloud_frame.glsl}): ten
 * vec4 (CM-6 added the four ambient and bounce colours), so std140 adds no padding and the members sit at byte offsets
 * 0, 16, ..., 144 of a 160-byte block.
 *
 * <p>This class only lays the values out; the ring buffer that carries them to the GPU is {@link CloudGpuFrame}. It
 * touches no GPU object, so the layout is tested without the game.
 */
public final class CloudFrameUniform {
    /** Byte offsets of the six members, in declaration order. */
    public static final int OFFSET_LIGHT_DIR_FLASH = 0;
    public static final int OFFSET_LIGHT_COLOR_RIM = 16;
    public static final int OFFSET_HAZE_COLOR_WHITE = 32;
    public static final int OFFSET_HAZE_PARAMS = 48;
    public static final int OFFSET_FAR_PARAMS = 64;
    public static final int OFFSET_TIME_STYLE = 80;
    /** CM-6: ambient colour by face class and the underside bounce colour. */
    public static final int OFFSET_AMBIENT_TOP = 96;
    public static final int OFFSET_AMBIENT_SIDE = 112;
    public static final int OFFSET_AMBIENT_BOTTOM = 128;
    public static final int OFFSET_BOUNCE_COLOR = 144;
    /** Member names as the shader declares them, in order. */
    public static final String[] MEMBERS = {"LightDirFlash", "LightColorRim", "HazeColorWhite", "HazeParams", "FarParams", "TimeStyle",
        "AmbientTop", "AmbientSide", "AmbientBottom", "BounceColor"};
    /** The block's size in bytes, as the game's own std140 calculator sizes six vec4. */
    public static final int SIZE = new Std140SizeCalculator()
            .putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().get();
    /** The uniform block's name in the shaders and bind group layouts. */
    public static final String BLOCK = "CloudFrame";

    private CloudFrameUniform() {}

    /** Writes {@code v} at the buffer's position in std140 order and leaves the position after the block. */
    public static void write(ByteBuffer out, CloudFrameValues v) {
        Std140Builder.intoBuffer(out)
                .putVec4(v.lightX, v.lightY, v.lightZ, v.flash)
                .putVec4(v.lightR, v.lightG, v.lightB, v.rimGain)
                .putVec4(v.hazeR, v.hazeG, v.hazeB, v.whiteout)
                .putVec4(v.inverseVisibility, v.hazeScaleHeight, v.cameraY, v.groundY)
                .putVec4(v.farStart, v.farLimit, v.depthFar, v.hazeStep)
                .putVec4(v.seconds, v.styleId, v.bands, v.fadeEnd)
                .putVec4(v.topR, v.topG, v.topB, 0)
                .putVec4(v.sideR, v.sideG, v.sideB, 0)
                .putVec4(v.bottomR, v.bottomG, v.bottomB, 0)
                .putVec4(v.bounceR, v.bounceG, v.bounceB, 0);
    }
}
