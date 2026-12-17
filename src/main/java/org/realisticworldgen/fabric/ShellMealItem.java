package org.realisticworldgen.fabric;

import net.minecraft.world.item.BoneMealItem;

/** R296, R302. Shell meal: the shells a sea otter leaves, gathered and crushed. Ground shell is calcium carbonate, which is
 *  what garden lime is and what bone meal largely is, and it does the same two things -- it sweetens sour ground and it
 *  feeds a crop. So it does exactly what bone meal does, by being bone meal's own item: nothing of the growth rules is
 *  copied or re-implemented here, because a second implementation of them would be a second set of bugs and would drift
 *  away from vanilla's the first time vanilla changed.
 *
 *  What it is not is a dye. Bone meal's white is the bone's, not the calcium's, and the recipes and tags that make bone meal
 *  a dye are not given to this. */
public final class ShellMealItem extends BoneMealItem {
    public ShellMealItem(Properties properties) {super(properties);}
}
