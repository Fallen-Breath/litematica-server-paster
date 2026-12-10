/*
 * This file is part of the Litematica Server Paster project, licensed under the
 * GNU Lesser General Public License v3.0
 *
 * Copyright (C) 2023  Fallen_Breath and contributors
 *
 * Litematica Server Paster is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Litematica Server Paster is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Litematica Server Paster.  If not, see <https://www.gnu.org/licenses/>.
 */

package me.fallenbreath.lmspaster.mixins;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.scheduler.tasks.TaskPasteSchematicPerChunkBase;
import fi.dy.masa.litematica.scheduler.tasks.TaskPasteSchematicPerChunkCommand;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.util.PasteNbtBehavior;
import fi.dy.masa.malilib.util.LayerRange;
import me.fallenbreath.lmspaster.LitematicaServerPasterMod;
import me.fallenbreath.lmspaster.network.ClientNetworkHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;

//#if MC >= 1.19.4
//$$ import java.util.function.Consumer;
//#endif

//#if MC >= 12106
//$$ import net.minecraft.world.level.storage.TagValueOutput;
//$$ import net.minecraft.util.ProblemReporter;
//#endif

@Mixin(TaskPasteSchematicPerChunkCommand.class)
public abstract class TaskPasteSchematicSetblockMixin extends TaskPasteSchematicPerChunkBase
{
	@Shadow(remap = false) @Final protected String setBlockCommand;

	//#if MC >= 1.19.4
	//$$ @Shadow(remap = false) protected int sentSetblockCommands;
	//#endif

	@Unique
	private ChunkAccess currentSchematicChunk;

	public TaskPasteSchematicSetblockMixin(Collection<SchematicPlacement> placements, LayerRange range, boolean changedBlocksOnly)
	{
		super(placements, range, changedBlocksOnly);
	}

	@Unique
	private static final String CUSTOM_COMMAND_PREFIX = String.format("##%s##", LitematicaServerPasterMod.MOD_ID);

	@ModifyVariable(
			method = "generateFillVolumes",
			at = @At(
					value = "INVOKE",
					target = "Lit/unimi/dsi/fastutil/longs/LongArrayList;clear()V"
			),
			ordinal = 0,
			remap = false
	)
	private boolean forcedSetIgnoreBeFromFill(boolean ignoreBeFromFill)
	{
		return ignoreBeFromFill || ClientNetworkHandler.isServerPasterAvailable();
	}

	@Override
	protected void
			//#if MC >= 11902
			//$$ sendCommand
			//#else
			sendCommandToServer
			//#endif
			(String command, LocalPlayer player)
	{
		if (command.startsWith(CUSTOM_COMMAND_PREFIX))
		{
			command = command.substring(CUSTOM_COMMAND_PREFIX.length());
			if (command.charAt(0) != '/')
			{
				command = '/' + command;
			}
			ClientNetworkHandler.sendCommand(command);
		}
		else
		{
			// origin behavior

			//#if MC >= 11902
			//$$ super.sendCommand
			//#else
			super.sendCommandToServer
			//#endif
							(command, player);
		}
	}

	@Inject(method = "pasteBlock", at = @At("HEAD"), remap = false)
	private void recordCurrentSchematicChunk(BlockPos pos, LevelChunk schematicChunk, ChunkAccess clientChunk, boolean ignoreLimit, CallbackInfo ci)
	{
		this.currentSchematicChunk = schematicChunk;
	}

	@ModifyExpressionValue(
			method = "queueSetBlockCommand(IIILnet/minecraft/world/level/block/state/BlockState;Ljava/util/function/Consumer;)V",
			slice = @Slice(
					from = @At(
							value = "FIELD",
							target = "Lfi/dy/masa/litematica/scheduler/tasks/TaskPasteSchematicPerChunkCommand;setBlockCommand:Ljava/lang/String;",
							remap = false
					)
			),
			at = @At(
					value = "INVOKE",
					target = "Ljava/lang/String;format(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;",
					remap = false,
					ordinal = 0
			)
	)
	private String useCustomLongChatPacketToPasteBlockNbtDirectly(String originalCommand, int x, int y, int z, BlockState state)
	{
		// only works when PasteNbtBehavior equals NONE
		if (Configs.Generic.PASTE_NBT_BEHAVIOR.getOptionListValue() != PasteNbtBehavior.NONE)
		{
			return originalCommand;
		}
		if (ClientNetworkHandler.isServerPasterAvailable())
		{
			BlockEntity blockEntity = this.currentSchematicChunk.getBlockEntity(new BlockPos(x, y, z));
			if (blockEntity != null)
			{
				String cmdName = this.setBlockCommand;
				String stateString = BlockStateParser.serialize(state);
				CompoundTag tag = blockEntity.saveWithoutMetadata(
						//#if MC >= 12006
						//$$ this.world.registryAccess()
						//#endif
				);
				tag.remove("id");
				tag.remove("x");
				tag.remove("y");
				tag.remove("z");
				String tagString = tag.toString();
				String command = String.format("/%s %s %s %s %s%s", cmdName, x, y, z, stateString, tagString);
				if (ClientNetworkHandler.canSendCommand(command))
				{
					LitematicaServerPasterMod.LOGGER.info("Pasting block {} at [{}, {}, {}] with nbt tag", state.getBlock().getName().getString(), x, y, z);
					return CUSTOM_COMMAND_PREFIX + command;
				}
			}
		}
		return originalCommand;
	}

	//#if MC >= 1.19.4
	//$$ @Inject(
	//$$ 		method = "specialPasteSignBlock",
	//$$ 		at = @At(
	//$$ 				value = "INVOKE",
	//$$ 				target = "Ljava/lang/String;length()I",
	//$$ 				ordinal = 0
	//$$ 		),
	//$$ 		cancellable = true,
	//$$ 		remap = false
	//$$ )
	//$$ private void queueSignPasteCommand(
	//$$ 		CallbackInfo ci,
	//$$ 		@Local(argsOnly = true) Consumer<String> commandHandler,
	//$$ 		@Local(name = "cmd") String command
	//$$ )
	//$$ {
	//$$ 	if (Configs.Generic.PASTE_NBT_BEHAVIOR.getOptionListValue() != PasteNbtBehavior.NONE)
	//$$ 	{
	//$$ 		return;
	//$$ 	}
	//$$ 	if (ClientNetworkHandler.isServerPasterAvailable())
	//$$ 	{
	//$$ 		String networkCommand = command.startsWith("/") ? command : "/" + command;
	//$$ 		if (ClientNetworkHandler.canSendCommand(networkCommand))
	//$$ 		{
	//$$ 			commandHandler.accept(CUSTOM_COMMAND_PREFIX + networkCommand);
	//$$ 			++this.sentSetblockCommands;
	//$$ 			ci.cancel();
	//$$ 		}
	//$$ 	}
	//$$ }
	//#endif

	@ModifyArg(
			method = "summonEntity",
			at = @At(
					value = "INVOKE",
					target = "Ljava/util/Queue;offer(Ljava/lang/Object;)Z",
					ordinal = 0,
					remap = false
			),
			remap = false
	)
	private Object useCustomLongChatPacketToPasteEntityNbtDirectly(Object obj, @Share("customCommand") LocalRef<String> customCommand)
	{
		String command = customCommand.get();
		if (command != null && obj instanceof String)
		{
			return CUSTOM_COMMAND_PREFIX + command;
		}
		return obj;
	}

	@ModifyExpressionValue(
			method = "summonEntity",
			at = @At(
					value = "INVOKE",
					target = "Ljava/lang/String;format(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;",
					remap = false
			),
			remap = false
	)
	private String useCustomLongChatPacketToPasteEntityNbtDirectly(
			String baseCommand,
			@Local(argsOnly = true) Entity entity,
			@Share("customCommand") LocalRef<String> customCommand,
			@Share("cancelEntityPaste") LocalBooleanRef cancelEntityPaste
	)
	{
		if (ClientNetworkHandler.isServerPasterAvailable())
		{
			if (entity != null)
			{
				if (entity.getVehicle() != null)
				{
					// acaciachan: don't paste passenger entities, they are already handled at the bottom-most entity
					cancelEntityPaste.set(true);
					return baseCommand;
				}

				//#if MC >= 12106
				//$$ CompoundTag tag;
				//$$ try (ProblemReporter.ScopedCollector logging = new ProblemReporter.ScopedCollector(entity.problemPath(), LitematicaServerPasterMod.LOGGER))
				//$$ {
				//$$     var view = TagValueOutput.createWithContext(logging, entity.registryAccess());
				//$$     entity.save(view);
				//$$     tag = view.buildResult();
				//$$ }
				//#else
				CompoundTag tag = entity.saveWithoutId(new CompoundTag());
				//#endif

				// like net.minecraft.client.Keyboard.copyEntity
				tag.remove("UUID");
				tag.remove("Pos");
				tag.remove("Dimension");

				String tagString = NbtUtils.toPrettyComponent(tag).getString();
				String command = baseCommand + " " + tagString;
				if (ClientNetworkHandler.canSendCommand(command))
				{
					LitematicaServerPasterMod.LOGGER.info("Summoning entity {} with nbt tag", entity.getType().getDescription().getString());
					customCommand.set(command);
				}
			}
		}
		return baseCommand;
	}

	@Inject(
			method = "summonEntity",
			at = @At(
					value = "INVOKE",
					target = "Ljava/util/Queue;offer(Ljava/lang/Object;)Z",
					remap = false
			),
			remap = false,
			cancellable = true
	)
	private void cancelNullCommand(CallbackInfo ci, @Share("cancelEntityPaste") LocalBooleanRef cancelEntityPaste)
	{
		if (cancelEntityPaste.get())
		{
			ci.cancel();
		}
	}
}
