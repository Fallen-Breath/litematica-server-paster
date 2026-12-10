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
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;
import java.util.function.Consumer;

//#if MC >= 1.19.4
//$$ import com.llamalad7.mixinextras.sugar.Local;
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

	@Unique
	@Nullable
	private String customCommand = null;

	@Inject(method = "pasteBlock", at = @At("HEAD"), remap = false)
	private void recordCurrentSchematicChunk(BlockPos pos, LevelChunk schematicChunk, ChunkAccess clientChunk, boolean ignoreLimit, CallbackInfo ci)
	{
		this.currentSchematicChunk = schematicChunk;
	}

	@Inject(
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
					target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V",
					remap = false,
					ordinal = 0
			)
	)
	private void useCustomLongChatPacketToPasteBlockNbtDirectly(int x, int y, int z, BlockState state, Consumer<String> commandHandler, CallbackInfo ci)
	{
		// only works when PasteNbtBehavior equals NONE
		if (Configs.Generic.PASTE_NBT_BEHAVIOR.getOptionListValue() != PasteNbtBehavior.NONE)
		{
			return;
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
					this.customCommand = command;
				}
			}
		}
	}

	@ModifyArg(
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
					target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V",
					ordinal = 0,
					remap = false
			)
	)
	private Object useCustomLongChatPacketToPasteBlockNbtDirectly_setBlock(Object obj)
	{
		return this.useCustomLongChatIfPossible(obj);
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
	private Object useCustomLongChatPacketToPasteEntityNbtDirectly(Object obj)
	{
		return this.useCustomLongChatIfPossible(obj);
	}

	@Unique
	private Object useCustomLongChatIfPossible(Object obj)
	{
		if (this.customCommand != null && obj instanceof String)
		{
			obj = CUSTOM_COMMAND_PREFIX + this.customCommand;
			this.customCommand = null;
		}
		return obj;
	}

	@Unique
	private Entity currentEntity;
	@Unique
	private boolean cancelThisEntityPaste;

	@Inject(method = "summonEntity", at = @At("HEAD"), remap = false)
	private void recordCurrentEntity(Entity entity, CallbackInfo ci)
	{
		this.currentEntity = entity;
	}

	@ModifyVariable(
			method = "summonEntity",
			at = @At(
					value = "STORE",
					target = "Ljava/lang/String;format(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;",
					ordinal = 0,
					remap = false
			),
			ordinal = 1,
			remap = false
	)
	private String useCustomLongChatPacketToPasteEntityNbtDirectly(String baseCommand)
	{
		this.cancelThisEntityPaste = false;
		if (ClientNetworkHandler.isServerPasterAvailable())
		{
			if (this.currentEntity != null)
			{
				if (this.currentEntity.getVehicle() != null)
				{
					// acaciachan: don't paste passenger entities, they are already handled at the bottom-most entity
					this.cancelThisEntityPaste = true;
					return baseCommand;
				}

				//#if MC >= 12106
				//$$ CompoundTag tag;
				//$$ try (ProblemReporter.ScopedCollector logging = new ProblemReporter.ScopedCollector(this.currentEntity.problemPath(), LitematicaServerPasterMod.LOGGER))
				//$$ {
				//$$     var view = TagValueOutput.createWithContext(logging, this.currentEntity.registryAccess());
				//$$     this.currentEntity.save(view);
				//$$     tag = view.buildResult();
				//$$ }
				//#else
				CompoundTag tag = this.currentEntity.saveWithoutId(new CompoundTag());
				//#endif

				// like net.minecraft.client.Keyboard.copyEntity
				tag.remove("UUID");
				tag.remove("Pos");
				tag.remove("Dimension");

				String tagString = NbtUtils.toPrettyComponent(tag).getString();
				String command = baseCommand + " " + tagString;
				if (ClientNetworkHandler.canSendCommand(command))
				{
					LitematicaServerPasterMod.LOGGER.info("Summoning entity {} with nbt tag", this.currentEntity.getType().getDescription().getString());
					this.customCommand = command;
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
	private void cancelNullCommand(Entity command, CallbackInfo ci)
	{
		if (this.cancelThisEntityPaste)
		{
			ci.cancel();
		}
	}
}
