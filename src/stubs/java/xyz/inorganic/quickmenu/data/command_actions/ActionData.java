package xyz.inorganic.quickmenu.data.command_actions;

public abstract class ActionData {
    protected ActionData() {}

    public abstract String getType();

    public abstract String getValue();

    public abstract String getTypeString();

    public abstract String getDisplayString();

    public abstract void run();
}
