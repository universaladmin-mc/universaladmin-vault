package dev.universaladmin.vault;

import dev.universaladmin.module.ModuleContext;
import dev.universaladmin.settings.SettingDefinition;
import dev.universaladmin.settings.SettingKey;
import dev.universaladmin.settings.SettingTypes;
import dev.universaladmin.settings.SettingValidators;
import dev.universaladmin.settings.SettingsService;
import java.time.Duration;

/** What {@code config.yml} says, read each time so that a change counts at once. */
final class VaultSettings implements ChangeMoneyAction.Rules {

    static final SettingKey<Double> CONFIRM_ABOVE = SettingKey.of("vault", "vault.confirm-above");
    static final SettingKey<Boolean> REQUIRE_REASON = SettingKey.of("vault", "vault.require-reason");
    static final SettingKey<Boolean> ALLOW_DEBT = SettingKey.of("vault", "vault.allow-debt");
    static final SettingKey<Duration> TIMEOUT = SettingKey.of("vault", "vault.timeout");

    private final SettingsService settings;

    VaultSettings(SettingsService settings) {
        this.settings = settings;
    }

    static void register(ModuleContext context) {
        context.registerSetting(SettingDefinition.builder(CONFIRM_ABOVE, SettingTypes.DOUBLE, 10_000.0)
                .description("Ask staff before more money than this is given, taken or set at once. 0 never asks.")
                .validator(SettingValidators.doubleRange(0, 1e15))
                .build());
        context.registerSetting(SettingDefinition.builder(REQUIRE_REASON, SettingTypes.BOOLEAN, false)
                .description("Nobody can change a balance without a reason for the audit log.")
                .build());
        context.registerSetting(SettingDefinition.builder(ALLOW_DEBT, SettingTypes.BOOLEAN, false)
                .description("Staff can take more than a player has. Only works if the economy plugin allows a negative balance.")
                .build());
        context.registerSetting(SettingDefinition.builder(TIMEOUT, SettingTypes.DURATION, Duration.ofSeconds(5))
                .description("How long to wait for the economy or permission plugin before saying that it does not answer.")
                .validator(SettingValidators.durationRange(Duration.ofSeconds(1), Duration.ofSeconds(60)))
                .build());
    }

    @Override
    public double confirmAbove() {
        return settings.get(CONFIRM_ABOVE);
    }

    @Override
    public boolean reasonRequired() {
        return settings.get(REQUIRE_REASON);
    }

    @Override
    public boolean debtAllowed() {
        return settings.get(ALLOW_DEBT);
    }

    Duration timeout() {
        return settings.get(TIMEOUT);
    }
}
