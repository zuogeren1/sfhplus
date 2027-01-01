package me.zuogeren.slimefunhelperplus.module.afkbot;

import me.matl114.utils.Debug;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.cookie.ClientboundCookieRequestPacket;
import net.minecraft.network.protocol.cookie.ServerboundCookieResponsePacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;

/**
 * 后台挂机小号的 PLAY 阶段包监听器：只响应保活、心跳、传送确认、区块批次、聊天与断开，其余渲染/实体包直接忽略。
 */
final class AfkBotGameListener implements ClientGamePacketListener, AfkBotConnections.BotPacketListener {
    private final AfkBotSession session;
    private final int gen;

    AfkBotGameListener(AfkBotSession session, int gen) {
        this.session = session;
        this.gen = gen;
    }

    @Override
    public boolean isAcceptingMessages() {
        Connection conn = session.connection();
        return session.currentGeneration() == gen && conn != null && conn.isConnected();
    }

    @Override
    public void onDisconnect(DisconnectionDetails details) {
        AfkBotConnections.unregister(session.connection());
        session.onConnectionClosed(gen, details);
    }

    @Override
    public void handleRequestCookie(ClientboundCookieRequestPacket p0) {
        session.send(new ServerboundCookieResponsePacket(p0.key(), null));
    }

    @Override
    public void handlePongResponse(net.minecraft.network.protocol.ping.ClientboundPongResponsePacket p0) {}

    @Override
    public boolean shouldHandleMessage(Packet<?> packet) {
        return isAcceptingMessages();
    }

    @Override
    public void handleKeepAlive(net.minecraft.network.protocol.common.ClientboundKeepAlivePacket p0) {
        session.sendKeepAlive(p0.getId());
    }

    @Override
    public void handlePing(net.minecraft.network.protocol.common.ClientboundPingPacket p0) {
        session.sendPong(p0.getId());
    }

    @Override
    public void handleCustomPayload(net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket p0) {
    }

    @Override
    public void handleDisconnect(net.minecraft.network.protocol.common.ClientboundDisconnectPacket p0) {
        session.onRemoteDisconnect(gen, p0.reason());
    }

    @Override
    public void handleResourcePackPush(net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket p0) {
        session.onResourcePackPush(p0.id());
    }

    @Override
    public void handleResourcePackPop(net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket p0) {
    }

    @Override
    public void handleUpdateTags(net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket p0) {
    }

    @Override
    public void handleStoreCookie(net.minecraft.network.protocol.common.ClientboundStoreCookiePacket p0) {
    }

    @Override
    public void handleTransfer(net.minecraft.network.protocol.common.ClientboundTransferPacket p0) {
    }

    @Override
    public void handleCustomReportDetails(net.minecraft.network.protocol.common.ClientboundCustomReportDetailsPacket p0) {
    }

    @Override
    public void handleServerLinks(net.minecraft.network.protocol.common.ClientboundServerLinksPacket p0) {
    }

    @Override
    public void handleClearDialog(net.minecraft.network.protocol.common.ClientboundClearDialogPacket p0) {
        session.onClearDialog();
    }

    @Override
    public void handleShowDialog(net.minecraft.network.protocol.common.ClientboundShowDialogPacket p0) {
        session.onShowDialog(p0.dialog());
    }

    @Override
    public void handleAddEntity(net.minecraft.network.protocol.game.ClientboundAddEntityPacket p0) {
    }

    @Override
    public void handleAddObjective(net.minecraft.network.protocol.game.ClientboundSetObjectivePacket p0) {
    }

    @Override
    public void handleAnimate(net.minecraft.network.protocol.game.ClientboundAnimatePacket p0) {
    }

    @Override
    public void handleHurtAnimation(net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket p0) {
    }

    @Override
    public void handleAwardStats(net.minecraft.network.protocol.game.ClientboundAwardStatsPacket p0) {
    }

    @Override
    public void handleRecipeBookAdd(net.minecraft.network.protocol.game.ClientboundRecipeBookAddPacket p0) {
    }

    @Override
    public void handleRecipeBookRemove(net.minecraft.network.protocol.game.ClientboundRecipeBookRemovePacket p0) {
    }

    @Override
    public void handleRecipeBookSettings(net.minecraft.network.protocol.game.ClientboundRecipeBookSettingsPacket p0) {
    }

    @Override
    public void handleBlockDestruction(net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket p0) {
    }

    @Override
    public void handleOpenSignEditor(net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket p0) {
    }

    @Override
    public void handleBlockEntityData(net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket p0) {
    }

    @Override
    public void handleBlockEvent(net.minecraft.network.protocol.game.ClientboundBlockEventPacket p0) {
    }

    @Override
    public void handleBlockUpdate(net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket p0) {
    }

    @Override
    public void handleSystemChat(net.minecraft.network.protocol.game.ClientboundSystemChatPacket p0) {
        session.onSystemChat(p0.content(), p0.overlay());
    }

    @Override
    public void handlePlayerChat(net.minecraft.network.protocol.game.ClientboundPlayerChatPacket p0) {
        session.onPlayerChat(p0);
    }

    @Override
    public void handleDisguisedChat(net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket p0) {
        session.onDisguisedChat(p0.message(), p0.chatType());
    }

    @Override
    public void handleDeleteChat(net.minecraft.network.protocol.game.ClientboundDeleteChatPacket p0) {
    }

    @Override
    public void handleChunkBlocksUpdate(net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket p0) {
    }

    @Override
    public void handleMapItemData(net.minecraft.network.protocol.game.ClientboundMapItemDataPacket p0) {
    }

    @Override
    public void handleContainerClose(net.minecraft.network.protocol.game.ClientboundContainerClosePacket p0) {
    }

    @Override
    public void handleContainerContent(net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket p0) {
    }

    @Override
    public void handleMountScreenOpen(net.minecraft.network.protocol.game.ClientboundMountScreenOpenPacket p0) {
    }

    @Override
    public void handleContainerSetData(net.minecraft.network.protocol.game.ClientboundContainerSetDataPacket p0) {
    }

    @Override
    public void handleContainerSetSlot(net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket p0) {
    }

    @Override
    public void handleEntityEvent(net.minecraft.network.protocol.game.ClientboundEntityEventPacket p0) {
    }

    @Override
    public void handleEntityLinkPacket(net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket p0) {
    }

    @Override
    public void handleSetEntityPassengersPacket(net.minecraft.network.protocol.game.ClientboundSetPassengersPacket p0) {
    }

    @Override
    public void handleExplosion(net.minecraft.network.protocol.game.ClientboundExplodePacket p0) {
    }

    @Override
    public void handleGameEvent(net.minecraft.network.protocol.game.ClientboundGameEventPacket p0) {
    }

    @Override
    public void handleLevelChunkWithLight(net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket p0) {
    }

    @Override
    public void handleChunksBiomes(net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket p0) {
    }

    @Override
    public void handleForgetLevelChunk(net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket p0) {
    }

    @Override
    public void handleLevelEvent(net.minecraft.network.protocol.game.ClientboundLevelEventPacket p0) {
    }

    @Override
    public void handleLogin(net.minecraft.network.protocol.game.ClientboundLoginPacket p0) {
        session.onPlayLogin(gen, p0.playerId());
    }

    @Override
    public void handleMoveEntity(net.minecraft.network.protocol.game.ClientboundMoveEntityPacket p0) {
    }

    @Override
    public void handleMinecartAlongTrack(net.minecraft.network.protocol.game.ClientboundMoveMinecartPacket p0) {
    }

    @Override
    public void handleMovePlayer(net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket p0) {
        session.onPlayerPosition(p0);
    }

    @Override
    public void handleRotatePlayer(net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket p0) {
    }

    @Override
    public void handleParticleEvent(net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket p0) {
    }

    @Override
    public void handlePlayerAbilities(net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket p0) {
    }

    @Override
    public void handleGameRuleValues(net.minecraft.network.protocol.game.ClientboundGameRuleValuesPacket p0) {
    }

    @Override
    public void handlePlayerInfoRemove(net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket p0) {
    }

    @Override
    public void handlePlayerInfoUpdate(net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket p0) {
    }

    @Override
    public void handleRemoveEntities(net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket p0) {
    }

    @Override
    public void handleRemoveMobEffect(net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket p0) {
    }

    @Override
    public void handleRespawn(net.minecraft.network.protocol.game.ClientboundRespawnPacket p0) {
    }

    @Override
    public void handleRotateMob(net.minecraft.network.protocol.game.ClientboundRotateHeadPacket p0) {
    }

    @Override
    public void handleSetHeldSlot(net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket p0) {
    }

    @Override
    public void handleSetDisplayObjective(net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket p0) {
    }

    @Override
    public void handleSetEntityData(net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket p0) {
    }

    @Override
    public void handleSetEntityMotion(net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket p0) {
    }

    @Override
    public void handleSetEquipment(net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket p0) {
    }

    @Override
    public void handleSetExperience(net.minecraft.network.protocol.game.ClientboundSetExperiencePacket p0) {
    }

    @Override
    public void handleSetHealth(net.minecraft.network.protocol.game.ClientboundSetHealthPacket p0) {
        session.onHealthUpdate(p0.getHealth());
    }

    @Override
    public void handleSetPlayerTeamPacket(net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket p0) {
    }

    @Override
    public void handleSetScore(net.minecraft.network.protocol.game.ClientboundSetScorePacket p0) {
    }

    @Override
    public void handleResetScore(net.minecraft.network.protocol.game.ClientboundResetScorePacket p0) {
    }

    @Override
    public void handleSetSpawn(net.minecraft.network.protocol.game.ClientboundSetDefaultSpawnPositionPacket p0) {
    }

    @Override
    public void handleSetTime(net.minecraft.network.protocol.game.ClientboundSetTimePacket p0) {
    }

    @Override
    public void handleSoundEvent(net.minecraft.network.protocol.game.ClientboundSoundPacket p0) {
    }

    @Override
    public void handleSoundEntityEvent(net.minecraft.network.protocol.game.ClientboundSoundEntityPacket p0) {
    }

    @Override
    public void handleTakeItemEntity(net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket p0) {
    }

    @Override
    public void handleEntityPositionSync(net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket p0) {
    }

    @Override
    public void handleTeleportEntity(net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket p0) {
    }

    @Override
    public void handleTickingState(net.minecraft.network.protocol.game.ClientboundTickingStatePacket p0) {
    }

    @Override
    public void handleTickingStep(net.minecraft.network.protocol.game.ClientboundTickingStepPacket p0) {
    }

    @Override
    public void handleUpdateAttributes(net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket p0) {
    }

    @Override
    public void handleUpdateMobEffect(net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket p0) {
    }

    @Override
    public void handlePlayerCombatEnd(net.minecraft.network.protocol.game.ClientboundPlayerCombatEndPacket p0) {
    }

    @Override
    public void handlePlayerCombatEnter(net.minecraft.network.protocol.game.ClientboundPlayerCombatEnterPacket p0) {
    }

    @Override
    public void handlePlayerCombatKill(net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket p0) {
    }

    @Override
    public void handleChangeDifficulty(net.minecraft.network.protocol.game.ClientboundChangeDifficultyPacket p0) {
    }

    @Override
    public void handleSetCamera(net.minecraft.network.protocol.game.ClientboundSetCameraPacket p0) {
    }

    @Override
    public void handleInitializeBorder(net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket p0) {
    }

    @Override
    public void handleSetBorderLerpSize(net.minecraft.network.protocol.game.ClientboundSetBorderLerpSizePacket p0) {
    }

    @Override
    public void handleSetBorderSize(net.minecraft.network.protocol.game.ClientboundSetBorderSizePacket p0) {
    }

    @Override
    public void handleSetBorderWarningDelay(net.minecraft.network.protocol.game.ClientboundSetBorderWarningDelayPacket p0) {
    }

    @Override
    public void handleSetBorderWarningDistance(net.minecraft.network.protocol.game.ClientboundSetBorderWarningDistancePacket p0) {
    }

    @Override
    public void handleSetBorderCenter(net.minecraft.network.protocol.game.ClientboundSetBorderCenterPacket p0) {
    }

    @Override
    public void handleTabListCustomisation(net.minecraft.network.protocol.game.ClientboundTabListPacket p0) {
    }

    @Override
    public void handleBossUpdate(net.minecraft.network.protocol.game.ClientboundBossEventPacket p0) {
    }

    @Override
    public void handleItemCooldown(net.minecraft.network.protocol.game.ClientboundCooldownPacket p0) {
    }

    @Override
    public void handleMoveVehicle(net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket p0) {
    }

    @Override
    public void handleUpdateAdvancementsPacket(net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket p0) {
    }

    @Override
    public void handleSelectAdvancementsTab(net.minecraft.network.protocol.game.ClientboundSelectAdvancementsTabPacket p0) {
    }

    @Override
    public void handlePlaceRecipe(net.minecraft.network.protocol.game.ClientboundPlaceGhostRecipePacket p0) {
    }

    @Override
    public void handleCommands(net.minecraft.network.protocol.game.ClientboundCommandsPacket p0) {
    }

    @Override
    public void handleStopSoundEvent(net.minecraft.network.protocol.game.ClientboundStopSoundPacket p0) {
    }

    @Override
    public void handleCommandSuggestions(net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket p0) {
    }

    @Override
    public void handleUpdateRecipes(net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket p0) {
    }

    @Override
    public void handleLookAt(net.minecraft.network.protocol.game.ClientboundPlayerLookAtPacket p0) {
    }

    @Override
    public void handleTagQueryPacket(net.minecraft.network.protocol.game.ClientboundTagQueryPacket p0) {
    }

    @Override
    public void handleLightUpdatePacket(net.minecraft.network.protocol.game.ClientboundLightUpdatePacket p0) {
    }

    @Override
    public void handleOpenBook(net.minecraft.network.protocol.game.ClientboundOpenBookPacket p0) {
    }

    @Override
    public void handleOpenScreen(net.minecraft.network.protocol.game.ClientboundOpenScreenPacket p0) {
    }

    @Override
    public void handleMerchantOffers(net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket p0) {
    }

    @Override
    public void handleSetChunkCacheRadius(net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket p0) {
    }

    @Override
    public void handleSetSimulationDistance(net.minecraft.network.protocol.game.ClientboundSetSimulationDistancePacket p0) {
    }

    @Override
    public void handleSetChunkCacheCenter(net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket p0) {
    }

    @Override
    public void handleBlockChangedAck(net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket p0) {
    }

    @Override
    public void setActionBarText(net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket p0) {
    }

    @Override
    public void setSubtitleText(net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket p0) {
    }

    @Override
    public void setTitleText(net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket p0) {
    }

    @Override
    public void setTitlesAnimation(net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket p0) {
    }

    @Override
    public void handleTitlesClear(net.minecraft.network.protocol.game.ClientboundClearTitlesPacket p0) {
    }

    @Override
    public void handleServerData(net.minecraft.network.protocol.game.ClientboundServerDataPacket p0) {
    }

    @Override
    public void handleCustomChatCompletions(net.minecraft.network.protocol.game.ClientboundCustomChatCompletionsPacket p0) {
    }

    @Override
    public void handleBundlePacket(net.minecraft.network.protocol.game.ClientboundBundlePacket p0) {
        for (var sub : p0.subPackets()) {
            if (!isAcceptingMessages()) {
                break;
            }
            try {
                sub.handle(this);
            } catch (Throwable t) {
                Debug.info("[SFH+]" + session.prefix() + " Bundle 子包处理异常("
                        + (sub == null ? "null" : sub.getClass().getSimpleName()) + "): " + t.getMessage());
            }
        }
    }

    @Override
    public void handleDamageEvent(net.minecraft.network.protocol.game.ClientboundDamageEventPacket p0) {
    }

    @Override
    public void handleConfigurationStart(net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket p0) {
    }

    @Override
    public void handleChunkBatchStart(net.minecraft.network.protocol.game.ClientboundChunkBatchStartPacket p0) {
    }

    @Override
    public void handleChunkBatchFinished(net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket p0) {
        session.onChunkBatchFinished();
    }

    @Override
    public void handleDebugSample(net.minecraft.network.protocol.game.ClientboundDebugSamplePacket p0) {
    }

    @Override
    public void handleProjectilePowerPacket(net.minecraft.network.protocol.game.ClientboundProjectilePowerPacket p0) {
    }

    @Override
    public void handleSetCursorItem(net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket p0) {
    }

    @Override
    public void handleSetPlayerInventory(net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket p0) {
    }

    @Override
    public void handleTestInstanceBlockStatus(net.minecraft.network.protocol.game.ClientboundTestInstanceBlockStatus p0) {
    }

    @Override
    public void handleWaypoint(net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket p0) {
    }

    @Override
    public void handleDebugChunkValue(net.minecraft.network.protocol.game.ClientboundDebugChunkValuePacket p0) {
    }

    @Override
    public void handleDebugBlockValue(net.minecraft.network.protocol.game.ClientboundDebugBlockValuePacket p0) {
    }

    @Override
    public void handleDebugEntityValue(net.minecraft.network.protocol.game.ClientboundDebugEntityValuePacket p0) {
    }

    @Override
    public void handleDebugEvent(net.minecraft.network.protocol.game.ClientboundDebugEventPacket p0) {
    }

    @Override
    public void handleGameTestHighlightPos(net.minecraft.network.protocol.game.ClientboundGameTestHighlightPosPacket p0) {
    }

    @Override
    public void handleLowDiskSpaceWarning(net.minecraft.network.protocol.game.ClientboundLowDiskSpaceWarningPacket p0) {
    }

    //#if MC >= 260300
    //$$ @Override
    //$$ public void handlePostEffects(net.minecraft.network.protocol.common.ClientboundPostEffectsPacket p0) {}
    //$$ @Override
    //$$ public void handleSwingAnimation(net.minecraft.network.protocol.game.ClientboundSwingAnimationPacket p0) {}
    //$$ @Override
    //$$ public void handleAddTransientBlockPacket(net.minecraft.network.protocol.game.ClientboundAddTransientBlockPacket p0) {}
    //#endif
    //#if MC >= 260400
    //$$ @Override
    //$$ public void handleAddEntityMotion(net.minecraft.network.protocol.game.ClientboundAddEntityMotionPacket p0) {}
    //$$ @Override
    //$$ public void onPacketError(net.minecraft.network.protocol.Packet<?> packet, Exception exception) {
    //$$     Debug.info("[SFH+]" + session.prefix() + " 游戏阶段包处理异常("
    //$$             + (packet == null ? "null" : packet.getClass().getSimpleName()) + "): "
    //$$             + (exception == null ? "null" : exception.getMessage()));
    //$$ }
    //#endif

}
