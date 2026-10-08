package com.propertyagent.server.customerservice.repository;

import com.propertyagent.server.customerservice.dto.ConversationStatsAggregate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * 07.b 会话统计与暂停过滤专用只读组合 Mapper（ADR-021 批准的窄范围例外）。
 *
 * <p>边界（ADR-021 / System Design §5.2 / 编码约定 §2.2）：</p>
 * <ul>
 *   <li>仅组合读取 conversation、message、agent_control、owner_contact/owner_account、
 *       property_unit 的最小事实；事实表写路径仍归原模块，本 Mapper 无任何写方法；</li>
 *   <li>只用 EXISTS 等集合谓词在数据库内过滤/聚合，不向 Java 物化无界 ID/实体集合；</li>
 *   <li>每条 SQL 显式绑定可信 Tenant/Community（FORCE RLS 之外的双保险）；</li>
 *   <li>SQL 全部参数化，keyword 经调用方转义后绑定，不拼接动态 SQL 片段；</li>
 *   <li>本例外仅限 P016-B04 07.b，不得推广到其他 Candidate 或任何跨模块写入。</li>
 * </ul>
 *
 * <p>查询形状已经 2026-10-07 合成基准 EXPLAIN 取证（evidence/P016-B04-07b-evidence.md）。</p>
 */
@Mapper
public interface ConversationStatsMapper {

    /**
     * 统计聚合：cohort（最早 OWNER 入站消息的上海日期落在窗口）+ 状态计数 +
     * 未首响数 + 首响中位数/样本数 + 来源计数，单次 Aggregate 完成。
     *
     * <p>事件双条件：消息须同时满足快照可见与 created_at &lt;= asOf（契约 asOf 语义）；
     * 最早 OWNER 消息按 created_at 升序、时间相同按 Message UUID 升序稳定确定（tie-break）。</p>
     */
    @Select("""
            <script>
            SELECT
              count(*) AS total_count,
              count(*) FILTER (WHERE c.status = 'OPEN') AS open_count,
              count(*) FILTER (WHERE c.control_state = 'HUMAN_TAKEOVER') AS human_takeover_count,
              count(*) FILTER (WHERE c.status = 'RESOLVED') AS resolved_count,
              count(*) FILTER (WHERE fs.first_staff_at IS NULL) AS unanswered_count,
              percentile_cont(0.5) WITHIN GROUP (
                ORDER BY EXTRACT(EPOCH FROM (fs.first_staff_at - fo.first_owner_at))
              ) FILTER (WHERE fs.first_staff_at IS NOT NULL) AS first_response_median_seconds,
              count(*) FILTER (WHERE fs.first_staff_at IS NOT NULL) AS first_response_sample_count,
              count(*) FILTER (WHERE fo.first_owner_channel = 'OWNER_WEB') AS ch_owner_web,
              count(*) FILTER (WHERE fo.first_owner_channel = 'WECHAT') AS ch_wechat,
              count(*) FILTER (WHERE fo.first_owner_channel = 'PHONE') AS ch_phone,
              count(*) FILTER (WHERE fo.first_owner_channel = 'OFFLINE') AS ch_offline,
              count(*) FILTER (WHERE fo.first_owner_channel = 'OTHER') AS ch_other
            FROM conversation c
            JOIN LATERAL (
              SELECT m.created_at AS first_owner_at, m.channel AS first_owner_channel
              FROM message m
              WHERE m.tenant_id = #{tenantId} AND m.community_id = #{communityId}
                AND m.conversation_id = c.id AND m.sender_type = 'OWNER'
                AND m.created_at &lt;= #{asOf}
              ORDER BY m.created_at ASC, m.id ASC
              LIMIT 1
            ) fo ON true
            LEFT JOIN LATERAL (
              SELECT m.created_at AS first_staff_at
              FROM message m
              WHERE m.tenant_id = #{tenantId} AND m.community_id = #{communityId}
                AND m.conversation_id = c.id AND m.sender_type = 'STAFF'
                AND m.created_at &gt; fo.first_owner_at AND m.created_at &lt;= #{asOf}
              ORDER BY m.created_at ASC, m.id ASC
              LIMIT 1
            ) fs ON true
            WHERE c.tenant_id = #{tenantId} AND c.community_id = #{communityId}
              AND fo.first_owner_at &gt;= #{windowStart} AND fo.first_owner_at &lt; #{windowEnd}
              <if test="status != null and status != ''">
              AND c.status = #{status}
              </if>
              <if test="controlState == 'PAUSED'">
              AND EXISTS (SELECT 1 FROM agent_control ac
                          WHERE ac.tenant_id = #{tenantId} AND ac.community_id = #{communityId}
                            AND ac.state = 'PAUSED'
                            AND ((ac.scope_type = 'CONVERSATION' AND ac.scope_id = c.id)
                              OR (ac.scope_type = 'OWNER' AND ac.scope_id = c.owner_account_id)
                              OR (ac.scope_type = 'AGENT' AND ac.scope_id = #{agentScopeId})))
              </if>
              <if test="controlState != null and controlState != '' and controlState != 'PAUSED'">
              AND c.control_state = #{controlState}
              </if>
              <if test="keywordLike != null and keywordLike != ''">
              <!-- keyword 是当前筛选条件（与列表同语义），不叠加 created_at&lt;=asOf：事件双条件只约束
                   首响/来源事件事实；关键词命中由 REPEATABLE_READ 快照可见性兜底（M5 Review 💡-4） -->
              AND (c.owner_account_id IN (
                     SELECT oa.id FROM owner_account oa
                     JOIN owner_contact oc ON oc.id = oa.contact_id
                     WHERE oc.tenant_id = #{tenantId} AND oc.community_id = #{communityId}
                       AND oc.name LIKE #{keywordLike} ESCAPE '\\')
                   OR c.unit_id IN (
                     SELECT pu.id FROM property_unit pu
                     WHERE pu.tenant_id = #{tenantId} AND pu.community_id = #{communityId}
                       AND pu.name LIKE #{keywordLike} ESCAPE '\\')
                   OR EXISTS (SELECT 1 FROM message km
                              WHERE km.tenant_id = #{tenantId} AND km.community_id = #{communityId}
                                AND km.conversation_id = c.id
                                AND km.content LIKE #{keywordLike} ESCAPE '\\'))
              </if>
            </script>
            """)
    ConversationStatsAggregate selectStatistics(@Param("tenantId") UUID tenantId,
                                                @Param("communityId") UUID communityId,
                                                @Param("agentScopeId") UUID agentScopeId,
                                                @Param("asOf") Instant asOf,
                                                @Param("windowStart") Instant windowStart,
                                                @Param("windowEnd") Instant windowEnd,
                                                @Param("status") String status,
                                                @Param("controlState") String controlState,
                                                @Param("keywordLike") String keywordLike);

    /**
     * asOf 锚定：只读 REPEATABLE_READ 事务内的首个一致性数据库读取。
     *
     * <p>调用方须保证本语句最先执行（同一事务内 MyBatis-Plus 的 set_config 注入先于
     * 业务查询，快照锚定与该读取相邻，见 ExecPlan M2 约束 2）；返回数据库时钟时刻，
     * 不使用应用层时钟。</p>
     */
    @Select("SELECT statement_timestamp()")
    Instant selectStatementTimestamp();

    /**
     * 当前页批量暂停标记：返回命中的暂停 scope（有界输入，page size 内）。
     * 供列表/详情组装 agentPaused；禁止以全量会话 ID 调用。
     */
    @Select("""
            <script>
            SELECT DISTINCT ac.scope_type, ac.scope_id
            FROM agent_control ac
            WHERE ac.tenant_id = #{tenantId} AND ac.community_id = #{communityId}
              AND ac.state = 'PAUSED'
              AND (
                (ac.scope_type = 'AGENT' AND ac.scope_id = #{agentScopeId})
                <if test="conversationIds != null and conversationIds.size() > 0">
                OR (ac.scope_type = 'CONVERSATION' AND ac.scope_id IN
                    <foreach collection="conversationIds" item="id" open="(" separator="," close=")">#{id}</foreach>)
                </if>
                <if test="ownerAccountIds != null and ownerAccountIds.size() > 0">
                OR (ac.scope_type = 'OWNER' AND ac.scope_id IN
                    <foreach collection="ownerAccountIds" item="id" open="(" separator="," close=")">#{id}</foreach>)
                </if>
              )
            </script>
            """)
    List<PausedScopeRow> selectPausedScopes(@Param("tenantId") UUID tenantId,
                                            @Param("communityId") UUID communityId,
                                            @Param("agentScopeId") UUID agentScopeId,
                                            @Param("conversationIds") Collection<UUID> conversationIds,
                                            @Param("ownerAccountIds") Collection<UUID> ownerAccountIds);

    /** 暂停 scope 命中行（scope_type + scope_id）。 */
    record PausedScopeRow(String scopeType, UUID scopeId) {
    }
}
