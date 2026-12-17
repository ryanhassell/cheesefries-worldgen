package org.realisticworldgen.fabric.ageing;

/** Bronze's own ageing enum (design 1.1: one enum per metal, because vanilla keys ageing on the enum's class, and a metal using
 *  copper's WeatherState would freeze, and be frozen by, copper within 4 blocks). Bright, statuary brown, green patina. */
public enum BronzeAge {BRIGHT,BROWN,GREEN}
