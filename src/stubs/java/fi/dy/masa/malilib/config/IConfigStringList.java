package fi.dy.masa.malilib.config;

import java.util.List;

public interface IConfigStringList extends IConfigBase {
    List<String> getStrings();

    void setStrings(List<String> strings);

    void setModified();
}
