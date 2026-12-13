package joserodpt.realmines.api.mine.components;

public enum RMineSettings {
    BREAK_PERMISSION("settings.break-permission", "Mine break permission"),
    DISCARD_BREAK_ACTION_MESSAGES("settings.discard-break-action-messages", "Discard break action messages"),
    SEND_MINED_ITEMS_TO_INVENTORY("settings.send-mined-items-to-inventory", "Send mined items to inventory"),
    IGNORE_FORTUNE_AND_SILK_TOUCH("settings.ignore-fortune-and-silk-touch", "Ignore Fortune and Silk Touch"),
    BLOCK_SETS_MODE("settings.block-sets-mode", "Block sets mode"),
    DEPTH_DIRECTION("settings.depth-direction", "Depth origin face"),
    ;

    private final String key, description;

    RMineSettings(String key, String description) {
        this.key = key;
        this.description = description;
    }

    public String getConfigKey() {
        return this.key;
    }

    public String getDescription() {
        return this.description;
    }
}