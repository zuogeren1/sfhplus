package fi.dy.masa.litematica.schematic.placement;

import com.google.common.collect.ImmutableMap;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.selection.Box;

public class SchematicPlacement {
    public boolean matchesRequirement(SubRegionPlacement.RequiredEnabled requirement) {
        return false;
    }

    public ImmutableMap<String, Box> getSubRegionBoxes(SubRegionPlacement.RequiredEnabled requirement) {
        return ImmutableMap.of();
    }

    public MaterialListBase getMaterialList() {
        return null;
    }
}
