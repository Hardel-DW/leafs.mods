package fr.hardel.leafs;

import fr.hardel.shared.transform.KnotSharedTransformer;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

public final class LeafsPreLaunch implements PreLaunchEntrypoint {

    @Override
    public void onPreLaunch() {
        KnotSharedTransformer.install();
    }
}
