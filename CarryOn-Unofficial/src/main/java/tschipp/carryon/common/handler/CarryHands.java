package tschipp.carryon.common.handler;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;

/**
 * 主手槽解析（1.7.10 / Backhand 兼容）。
 *
 * <h3>为什么不能只用 {@code player.getHeldItem()}</h3>
 * 1.7.10 的"主手"就是 {@code inventory.currentItem} 指向的快捷栏格。
 * 装了 Backhand 后，{@code currentItem} 还会被临时切到追加的副手槽（下标 36）：
 * 此时 {@code player.getHeldItem()} / {@code InventoryPlayer.getCurrentItem()}
 * 经 Backhand 的 mixin 重定向，返回的是<b>副手</b>物品；而 {@code Hands.getMainhand()}
 * 正是基于它，于是"主手"的读写会落到副手槽上。
 *
 * <p>典型后果：Backhand 的一次右键会对主手、副手各发一次
 * {@code C02PacketUseEntity(INTERACT)}（两次之间夹着切到副手槽的
 * {@code C09PacketHeldItemChange}）。CarryOn 的拾取/叠放若是按
 * {@code currentItem} 读写主手，第二次事件就会读到副手槽、或把搬运物写进副手槽，
 * 导致同一份实体 NBT 被生成两次。
 *
 * <p>本类只做一件事：始终解析出真正的<b>主手快捷栏槽位 0..8</b>，
 * 读写在槽位上完成，不经过带副手重定向的 {@code getCurrentItem()}。
 * Backhand 的槽位信息全部走反射，未安装时直接退化为 {@code currentItem}。
 */
public final class CarryHands
{
	private static final String BACKHAND_UTILS = "xonin.backhand.api.core.BackhandUtils";
	private static final String BACKHAND_PLAYER = "xonin.backhand.api.core.IBackhandPlayer";
	private static final String MAINHAND_SLOT_FIELD = "backhand$mainhandSlot";

	private static boolean resolved;
	private static Method getOffhandSlot;
	private static Method getMainhandItem;
	private static Method setMainhandSlot;
	private static Field mainhandSlotField;

	private CarryHands()
	{
	}

	private static synchronized void resolve()
	{
		if (resolved)
			return;
		resolved = true;

		try
		{
			Class<?> utils = Class.forName(BACKHAND_UTILS);
			getOffhandSlot = utils.getMethod("getOffhandSlot", EntityPlayer.class);
		}
		catch (Throwable ignored)
		{
			getOffhandSlot = null;
		}

		try
		{
			Class<?> playerApi = Class.forName(BACKHAND_PLAYER);
			getMainhandItem = playerApi.getMethod("getMainhandItem");
			setMainhandSlot = playerApi.getMethod("setMainhandSlot", int.class);
		}
		catch (Throwable ignored)
		{
			getMainhandItem = null;
			setMainhandSlot = null;
		}
	}

	private static int readOffhandSlot(EntityPlayer player)
	{
		resolve();
		if (getOffhandSlot == null)
			return -1;
		try
		{
			return ((Number) getOffhandSlot.invoke(null, player)).intValue();
		}
		catch (Throwable t)
		{
			return -1;
		}
	}

	private static ItemStack readBackhandMainhandItem(EntityPlayer player)
	{
		resolve();
		if (getMainhandItem == null)
			return null;
		try
		{
			return (ItemStack) getMainhandItem.invoke(player);
		}
		catch (Throwable t)
		{
			return null;
		}
	}

	private static Field findMainhandSlotField(EntityPlayer player)
	{
		Field f = mainhandSlotField;
		if (f != null)
			return f;
		try
		{
			Class<?> c = player.getClass();
			while (c != null && c != Object.class)
			{
				try
				{
					f = c.getDeclaredField(MAINHAND_SLOT_FIELD);
					break;
				}
				catch (NoSuchFieldException ignored)
				{
					c = c.getSuperclass();
				}
			}
			if (f == null)
				return null;
			f.setAccessible(true);
			mainhandSlotField = f;
			return f;
		}
		catch (Throwable t)
		{
			return null;
		}
	}

	private static int readStoredMainhandSlot(EntityPlayer player)
	{
		try
		{
			Field f = findMainhandSlotField(player);
			return f == null ? -1 : f.getInt(player);
		}
		catch (Throwable t)
		{
			return -1;
		}
	}

	/**
	 * 把"当前选中的主手槽"写回 Backhand 记录的 {@code backhand$mainhandSlot}。
	 *
	 * <p>Backhand 自己只在收到切槽包时更新该字段；HotbarLockServer 直接改
	 * {@code inventory.currentItem}、或玩家刚登录还没发过切槽包时，它可能仍是旧值。
	 * 不同步的话，点击过程中 Backhand 临时切到副手槽后，我们按旧值就会读错主手槽。
	 */
	private static void syncStoredMainhandSlot(EntityPlayer player, int slot)
	{
		resolve();
		try
		{
			if (setMainhandSlot != null)
			{
				setMainhandSlot.invoke(player, slot);
				return;
			}
			Field f = findMainhandSlotField(player);
			if (f != null)
				f.setInt(player, slot);
		}
		catch (Throwable ignored)
		{
		}
	}

	/** 真正的主手快捷栏槽位（0..8）；无法解析返回 -1。 */
	public static int getMainhandSlot(EntityPlayer player)
	{
		if (player == null || player.inventory == null)
			return -1;

		int current = player.inventory.currentItem;
		int off = readOffhandSlot(player);
		if (off < 0)
			return current;

		if (current != off)
		{
			if (current >= 0 && current < 9 && readStoredMainhandSlot(player) != current)
				syncStoredMainhandSlot(player, current);
			return current;
		}

		// 当前选中的是 Backhand 副手槽：主手槽取 Backhand 记录的上一次主手槽位
		int stored = readStoredMainhandSlot(player);
		if (stored >= 0 && stored < 9)
			return stored;

		// 字段读不到时按主手物品引用反查（仅当主手物品非空）
		ItemStack mainItem = readBackhandMainhandItem(player);
		if (mainItem != null)
		{
			for (int i = 0; i < 9; i++)
			{
				if (player.inventory.getStackInSlot(i) == mainItem)
					return i;
			}
		}

		return -1;
	}

	public static ItemStack getMainhand(EntityPlayer player)
	{
		int slot = getMainhandSlot(player);
		if (slot < 0 || slot >= 9)
			return null;
		return player.inventory.getStackInSlot(slot);
	}

	public static void setMainhand(EntityPlayer player, ItemStack stack)
	{
		int slot = getMainhandSlot(player);
		if (slot < 0 || slot >= 9)
			return;
		player.inventory.setInventorySlotContents(slot, stack);
	}
}
