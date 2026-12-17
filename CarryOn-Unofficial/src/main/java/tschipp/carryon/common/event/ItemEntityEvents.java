package tschipp.carryon.common.event;

import java.util.ArrayList;
import java.util.UUID;

import cpw.mods.fml.common.eventhandler.Event.Result;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.network.NetworkRegistry.TargetPoint;
import net.backportapi.hand.Hands;
import net.backportapi.util.Worlds;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.passive.EntityHorse;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.event.entity.player.EntityInteractEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import tschipp.carryon.CarryOn;
import tschipp.carryon.common.config.Configs;
import tschipp.carryon.common.handler.CarryHands;
import tschipp.carryon.common.handler.CarryLock;
import tschipp.carryon.common.handler.PickupHandler;
import tschipp.carryon.common.handler.RegistrationHandler;
import tschipp.carryon.common.item.ItemEntity;
import tschipp.carryon.common.scripting.CarryOnOverride;
import tschipp.carryon.common.scripting.ScriptChecker;
import tschipp.carryon.network.client.CarrySlotPacket;

public class ItemEntityEvents
{
	@SubscribeEvent(priority = EventPriority.HIGH)
	public void onBlockClick(PlayerInteractEvent event)
	{
		if (event.action != PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK)
			return;

		EntityPlayer player = event.entityPlayer;
		ItemStack stack = CarryHands.getMainhand(player);

		if (stack == null || stack.getItem() != RegistrationHandler.itemEntity || !ItemEntity.hasEntityData(stack))
			return;

		// 与 ItemEvents 同理：接管右键，避免未潜行时被方块交互抢先
		event.useBlock = Result.DENY;
		event.useItem = Result.DENY;

		if (!event.world.isRemote)
			((ItemEntity) stack.getItem()).placeFromItem(stack, player, event.world, event.x, event.y, event.z, event.face);
	}

	@SubscribeEvent(priority = EventPriority.HIGH)
	public void onItemDropped(EntityJoinWorldEvent event)
	{
		Entity e = event.entity;
		World world = event.world;

		if (!(e instanceof EntityItem))
			return;

		EntityItem eitem = (EntityItem) e;
		ItemStack stack = eitem.getEntityItem();
		if (stack == null)
			return;

		if (stack.getItem() != RegistrationHandler.itemEntity || !ItemEntity.hasEntityData(stack))
			return;

		BlockPos pos = new BlockPos(eitem.posX, eitem.posY, eitem.posZ);
		Entity entity = ItemEntity.getEntity(stack, world);

		if (entity != null)
		{
			entity.setPosition(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
			world.spawnEntityInWorld(entity);
		}

		ItemEntity.clearEntityData(stack);
		eitem.setEntityItemStack(null);
	}

	/**
	 * 1.7.10 没有 PlayerInteractEvent.EntityInteract，实体交互是独立事件类。
	 */
	@SubscribeEvent(priority = EventPriority.HIGH)
	public void onEntityRightClick(EntityInteractEvent event)
	{
		EntityPlayer player = event.entityPlayer;

		if (!(player instanceof EntityPlayerMP))
			return;

		Entity entity = event.target;
		if (entity == null || entity.isDead)
			return;

		ItemStack main = CarryHands.getMainhand(player);
		ItemStack off = Hands.getOffhand(player);
		World world = player.worldObj;
		BlockPos pos = new BlockPos(entity.posX, entity.posY, entity.posZ);

		if (main == null && off == null && player.isSneaking())
		{
			// Backhand 的一次右键会按主手/副手各发一次 C02 INTERACT；第一次拾取已经把
			// 搬运物写进主手槽。这里再要求"全身没有搬运物"（CarryLock 会扫快捷栏 + 副手），
			// 即使第二次事件的 currentItem 指向副手槽，也不会对同一只生物再次生成搬运堆。
			if (CarryLock.isCarrying(player))
				return;

			ItemStack stack = new ItemStack(RegistrationHandler.itemEntity);

			if (entity.hurtResistantTime != 0)
				return;

			if (entity instanceof EntityAnimal)
				((EntityAnimal) entity).clearLeashed(true, true);

			if (!PickupHandler.canPlayerPickUpEntity(player, entity))
				return;

			if (!ItemEntity.storeEntityData(entity, world, stack))
				return;

			// 1.7.10 没有 IItemHandler；模组实体若有背包则走 IInventory
			if (entity instanceof IInventory)
			{
				IInventory inv = (IInventory) entity;
				for (int i = 0; i < inv.getSizeInventory(); i++)
					inv.setInventorySlotContents(i, null);
			}

			CarryOnOverride override = ScriptChecker.inspectEntity(entity);
			int overrideHash = override == null ? 0 : override.hashCode();
			int pickupSlot = CarryHands.getMainhandSlot(player);

			CarryOn.network.sendToAllAround(new CarrySlotPacket(pickupSlot >= 0 ? pickupSlot : player.inventory.currentItem, player.getEntityId(), overrideHash), new TargetPoint(world.provider.dimensionId, player.posX, player.posY, player.posZ, 256));
			entity.setDead();
			CarryHands.setMainhand(player, stack);
			event.setCanceled(true);
		}
		else if (main != null && main.getItem() == RegistrationHandler.itemEntity && ItemEntity.hasEntityData(main) && !player.isSneaking() && Configs.Settings.stackableEntities)
		{
			// 这里拿到的是真正的主手槽（CarryHands 解析）；副手槽里的重复堆不会被当成主手。
			stackEntityOn(player, world, entity, pos, main);
		}
	}

	/** 把手里抱着的生物叠到目标生物背上。 */
	private void stackEntityOn(EntityPlayer player, World world, Entity entity, BlockPos pos, ItemStack main)
	{
		if (world == null || world.isRemote || entity == null || entity.isDead || main == null || !ItemEntity.hasEntityData(main))
			return;

		Entity entityHeld = ItemEntity.getEntity(main, world);

		if (entity.hurtResistantTime != 0 || !(entityHeld instanceof EntityLivingBase) || entityHeld.isDead)
			return;

		UUID heldId = entityHeld.getUniqueID();
		if (heldId == null || heldId.equals(entity.getUniqueID()))
			return;

		// 防御：世界里已经有一只存活的同 UUID 实体。常见来源是旧版两次拾取留下的
		// 重复搬运堆，或同一份采集数据被第二次触发叠放；再生成只会多出一只。
		// 这时把手里这份过期数据消费掉（不生成、也不留下永远放不下的物品）。
		if (findLiveEntityByUUID(world, heldId) != null)
		{
			String heldName = ItemEntity.getEntityName(main);
			consumeStack(player, main, world);
			world.playSoundEffect(player.posX, player.posY, player.posZ, "note.bass", 0.5F, 1.5F);
			CarryOn.LOGGER.warn("[CarryOn] stack skipped: live entity with the same UUID already exists ("
					+ heldName + " uuid=" + heldId + ")");
			return;
		}

		double sizeHeldEntity = entityHeld.height * entityHeld.width;
		double distance = pos.distanceSqToCenter(player.posX, player.posY + 0.5, player.posZ);

		Entity lowestEntity = getLowestRidingEntity(entity);
		int numPassengers = getAllPassengers(lowestEntity);

		if (numPassengers >= Configs.Settings.maxEntityStackLimit - 1)
		{
			world.playSoundEffect(player.posX, player.posY, player.posZ, "note.bass", 0.5F, 1.5F);
			return;
		}

		Entity topEntity = getTopPassenger(lowestEntity);
		double sizeEntity = topEntity.height * topEntity.width;

		if (Configs.Settings.entitySizeMattersStacking && sizeHeldEntity > sizeEntity)
		{
			world.playSoundEffect(player.posX, player.posY, player.posZ, "note.bass", 0.5F, 1.5F);
			return;
		}

		if (topEntity instanceof EntityHorse)
			((EntityHorse) topEntity).setHorseTamed(true);

		// 先快照并消费手里的堆，再生成/挂载：即使同一 tick 内再次进入本方法，
		// 主手槽与 NBT 都已为空，无法第二次反序列化出同 UUID 的实体。
		// 若生成/挂载失败，用快照把物品原样放回主手槽（保持原来的失败不吞物品语义）。
		NBTTagCompound snapshot = main.hasTagCompound() ? (NBTTagCompound) main.getTagCompound().copy() : null;
		consumeStack(player, main, world);

		if (distance < 6)
		{
			double tempX = entity.posX;
			double tempY = entity.posY;
			double tempZ = entity.posZ;

			entityHeld.setPosition(tempX, tempY + 2.6, tempZ);
			if (!world.spawnEntityInWorld(entityHeld))
			{
				restoreStack(player, main, snapshot);
				world.playSoundEffect(player.posX, player.posY, player.posZ, "note.bass", 0.5F, 1.5F);
				return;
			}
			entityHeld.mountEntity(topEntity);
			entityHeld.setPosition(tempX, tempY, tempZ);
		}
		else
		{
			entityHeld.setPosition(entity.posX, entity.posY, entity.posZ);
			if (!world.spawnEntityInWorld(entityHeld))
			{
				restoreStack(player, main, snapshot);
				world.playSoundEffect(player.posX, player.posY, player.posZ, "note.bass", 0.5F, 1.5F);
				return;
			}
			entityHeld.mountEntity(topEntity);
		}

		// 挂载失败时（目标已有乘客、被拒绝等）把刚生成的实体收回去，
		// 否则它会原地站着，看起来就像"复制了一只"。
		if (entityHeld.ridingEntity != topEntity)
		{
			entityHeld.setDead();
			restoreStack(player, main, snapshot);
			world.playSoundEffect(player.posX, player.posY, player.posZ, "note.bass", 0.5F, 1.5F);
			return;
		}

		world.playSoundEffect(player.posX, player.posY, player.posZ, "random.pop", 0.5F, 1.5F);
	}

	/** 清空搬运堆里的实体数据并把它从主手槽拿走，通知客户端同步槽位。 */
	private static void consumeStack(EntityPlayer player, ItemStack stack, World world)
	{
		ItemEntity.clearEntityData(stack);
		CarryHands.setMainhand(player, null);
		CarryOn.network.sendToAllAround(new CarrySlotPacket(9, player.getEntityId()),
				new TargetPoint(world.provider.dimensionId, player.posX, player.posY, player.posZ, 256));
	}

	/** 生成/挂载失败时回滚：恢复 NBT 并放回主手槽。 */
	private static void restoreStack(EntityPlayer player, ItemStack stack, NBTTagCompound snapshot)
	{
		if (snapshot != null)
			stack.setTagCompound(snapshot);
		CarryHands.setMainhand(player, stack);
	}

	@SuppressWarnings("unchecked")
	private static Entity findLiveEntityByUUID(World world, UUID id)
	{
		for (Object o : new ArrayList<Object>(world.loadedEntityList))
		{
			Entity other = (Entity) o;
			if (other != null && !other.isDead && id.equals(other.getUniqueID()))
				return other;
		}
		return null;
	}

	/** 1.7.10 用 ridingEntity 链，没有 getLowestRidingEntity()。 */
	public static Entity getLowestRidingEntity(Entity entity)
	{
		Entity current = entity;
		while (current.ridingEntity != null)
			current = current.ridingEntity;
		return current;
	}

	public static int getAllPassengers(Entity entity)
	{
		int passengers = 0;
		Entity current = entity;
		while (current.riddenByEntity != null)
		{
			current = current.riddenByEntity;
			passengers++;
		}
		return passengers;
	}

	public static Entity getTopPassenger(Entity entity)
	{
		Entity current = entity;
		while (current.riddenByEntity != null)
			current = current.riddenByEntity;
		return current;
	}

	@SubscribeEvent
	public void onLivingUpdate(LivingUpdateEvent event)
	{
		EntityLivingBase entity = event.entityLiving;
		World world = entity.worldObj;
		ItemStack main = entity.getHeldItem();

		if (main == null || main.getItem() != RegistrationHandler.itemEntity || !ItemEntity.hasEntityData(main))
			return;

		BlockPos pos = new BlockPos(entity.posX, entity.posY, entity.posZ);
		BlockPos below = pos.offset(EnumFacing.DOWN);

		Material at = Worlds.getBlock(world, pos).getMaterial();
		Material under = Worlds.getBlock(world, below).getMaterial();

		if (at == Material.water || under == Material.water)
		{
			Entity contained = ItemEntity.getEntity(main, world);
			if (contained != null)
				entity.addVelocity(0, -0.01 * contained.height * contained.width, 0);
		}
	}
}
