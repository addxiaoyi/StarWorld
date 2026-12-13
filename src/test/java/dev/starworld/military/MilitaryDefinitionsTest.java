package dev.starworld.military;

import dev.starworld.integration.MilitarySupplyPort.Kind;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MilitaryDefinitionsTest {
    @TempDir Path directory;
    @Test void defaultInstallationPreservesAdminCostsAndRejectsFractionalOrUnknownInputs()throws Exception {
        Path file=directory.resolve("military.yml");MilitaryDefinitions.writeDefaults(file.toFile());String text=Files.readString(file);
        assertEquals(MilitaryDefinitions.defaults(),MilitaryDefinitions.load(file.toFile()));assertEquals(Map.of("minecraft:arrow",20L,"minecraft:iron_ingot",10L),MilitaryDefinitions.load(file.toFile()).cost(Kind.SIEGE,10));
        Files.writeString(file,text.replace("minecraft:bread: 1","minecraft:bread: 2"));MilitaryDefinitions.writeDefaults(file.toFile());assertEquals(Map.of("minecraft:bread",20L),MilitaryDefinitions.load(file.toFile()).cost(Kind.ARMY,10));
        for(String invalid:List.of(text.replace("minecraft:bread: 1","minecraft:bread: 0"),text.replace("minimum-interval: 2","minimum-interval: 1.5"),text+"unknown: true\n",text.replace("military-version: 1","military-version: 2"))){Files.writeString(file,invalid);assertThrows(IllegalArgumentException.class,()->MilitaryDefinitions.load(file.toFile()));}
    }
}
