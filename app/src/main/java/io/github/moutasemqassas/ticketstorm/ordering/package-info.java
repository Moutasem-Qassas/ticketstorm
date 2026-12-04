/**
 * Orders and their state machine.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Ordering",
        allowedDependencies = {"inventory","payments","catalog"}
)
package io.github.moutasemqassas.ticketstorm.ordering;
