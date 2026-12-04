/**
 * Sends emails to buyers.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Notification",
        allowedDependencies = {"payments","waitlist"}
)
package io.github.moutasemqassas.ticketstorm.notification;
