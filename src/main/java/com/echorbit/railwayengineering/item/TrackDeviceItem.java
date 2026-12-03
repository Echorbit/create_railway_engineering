package com.echorbit.railwayengineering.item;

/**
 * 标记接口：手里拿着这种物品时，右键 Create 轨道应当把落点放回轨道格本身，
 * 由物品直接替换方块，而不是走原版"放到点击面相邻格"的逻辑。
 *
 * <p>方块包需要判断手里的物品，但不能反向依赖具体的物品类，所以用这个空接口。
 */
public interface TrackDeviceItem {
}
