-- =============================================================================
-- 成员三：地图定位＋附近拼单 数据库增量脚本
-- 适用范围：已经部署、campus_group_order 表已存在但缺少取餐点经纬度列的旧库。
-- 全新库无需执行本脚本，group-order.sql 建表语句已包含 pickup_lat / pickup_lng。
-- 坐标体系：GCJ-02（火星坐标，与高德、腾讯地图一致）。
-- 两列允许 NULL：旧拼单不回填坐标，大厅按“距离未知”降级展示，不参与就近排序。
-- 本脚本只补列，不删除、不重建已有业务数据，可重复执行。
-- =============================================================================

DELIMITER $$

DROP PROCEDURE IF EXISTS campus_group_order_map_columns $$
CREATE PROCEDURE campus_group_order_map_columns()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = 'campus_group_order'
                     AND COLUMN_NAME = 'pickup_lat') THEN
        ALTER TABLE campus_group_order
            ADD COLUMN pickup_lat DECIMAL(10,6) NULL
            COMMENT '取餐点纬度，GCJ-02；旧拼单可为空' AFTER pickup_point;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = 'campus_group_order'
                     AND COLUMN_NAME = 'pickup_lng') THEN
        ALTER TABLE campus_group_order
            ADD COLUMN pickup_lng DECIMAL(10,6) NULL
            COMMENT '取餐点经度，GCJ-02；旧拼单可为空' AFTER pickup_lat;
    END IF;
END $$

DELIMITER ;

CALL campus_group_order_map_columns();
DROP PROCEDURE IF EXISTS campus_group_order_map_columns;
