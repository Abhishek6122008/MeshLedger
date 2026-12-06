package com.meshledger.sim;

/** Who a simulated user is. Only the simulator knows; the models have to work it out. */
public enum Kind {
    /** Pays within their allowance. */
    HONEST,
    /** Sometimes pays more than their allowance has left. */
    OVERSPENDER,
    /** Spends the same allowance twice, in two basements that don't touch. */
    DOUBLE_SPENDER,
    /** One of a group passing money around in circles to hide where it came from. */
    MULE
}
