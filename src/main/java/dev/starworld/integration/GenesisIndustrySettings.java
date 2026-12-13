package dev.starworld.integration;

import java.io.File;
import java.util.Objects;
import org.bukkit.configuration.file.YamlConfiguration;

public record GenesisIndustrySettings(boolean enabled, long jobsPerMachine, String occupation) {
  public GenesisIndustrySettings {
    Objects.requireNonNull(occupation, "occupation");
  }

  public static GenesisIndustrySettings load(File file) throws Exception {
    YamlConfiguration config = new YamlConfiguration();
    config.load(file);
    return new GenesisIndustrySettings(
        config.getBoolean("industry.genesis.enabled", true),
        config.getLong("industry.genesis.jobs-per-machine", 4),
        config.getString("industry.genesis.occupation", "industry"));
  }
}
