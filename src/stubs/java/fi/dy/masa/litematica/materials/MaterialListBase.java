package fi.dy.masa.litematica.materials;

import com.google.common.collect.ImmutableList;
import java.util.Collections;
import java.util.List;

public abstract class MaterialListBase {
    public ImmutableList<MaterialListEntry> getMaterialsAll() {
        return ImmutableList.of();
    }

    public List<MaterialListEntry> getMaterialsMissingOnly(boolean refresh) {
        return Collections.emptyList();
    }

    public int getMultiplier() {
        return 1;
    }

    public String getTitle() {
        return "";
    }
}
