package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 帖子分类，对应 forum_category。
 *
 * <p>帖子仍保存分类名称而不是 id，便于列表/详情直接展示和历史数据迁移；
 * forum_post.category 通过外键关联本表 name，重命名由 ON UPDATE CASCADE 同步到所有帖子。
 * 因此修改名称时不能绕开 CategoryService 直接改库，否则可能留下失去展示元数据的旧名称。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_category")
public class Category {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 分类名称，唯一；不能为虚拟筛选项“全部” */
    private String name;

    /** 展示用 emoji，不使用外键或图片，让管理员可直接从常用表情中选择 */
    private String emoji;

    /** 卡片封面的渐变色端点，均为 #RRGGBB */
    private String colorStart;
    private String colorEnd;

    /** 展示顺序，升序；新建时默认排在现有分类之后 */
    private Integer sortOrder;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
