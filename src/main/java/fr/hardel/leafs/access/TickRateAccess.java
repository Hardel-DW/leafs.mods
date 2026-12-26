package fr.hardel.leafs.access;

import fr.hardel.leafs.tick.TickState;

public interface TickRateAccess {

    TickState.Order leafs$step();

    TickState.Order leafs$sprint();
}
