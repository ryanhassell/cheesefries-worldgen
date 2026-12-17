package org.realisticworldgen.client.clouds.map;

/** A tile of the cloud map at one level of one layer group: {@code tx, tz} are tile indices in the level's cell lattice. */
public record MapTile(int group, int level, int tx, int tz) {}
