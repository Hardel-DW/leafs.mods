package fr.hardel.leafs.gametest;

import fixture.gametest.ModTickState;
import fr.hardel.transform.SharedCollection;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

public final class SharedCollectionsTest {

    @GameTest
    public void theStaticCollectionOfAModIsShared(GameTestHelper helper) {
        helper.assertTrue(ModTickState.SEEN instanceof SharedCollection, "the static map of a mod is a %s".formatted(ModTickState.SEEN.getClass().getName()));
        helper.succeed();
    }
}
