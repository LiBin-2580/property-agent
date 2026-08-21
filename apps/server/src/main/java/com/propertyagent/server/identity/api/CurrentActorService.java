package com.propertyagent.server.identity.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 当前操作者公开查询服务（Spring Modulith 命名空间暴露，P004-M3-2 审查建议 6）。
 *
 * <p>customerservice 补录/发送客服消息需取当前内部账号的显示名（sender_name），
 * 而 {@code InternalAccountPrincipal} 位于 identity 内部包（非 @NamedInterface 暴露面）；
 * 为保持 Modulith 边界，本接口在 identity.api 暴露"当前内部账号信息"，
 * 实现留在 identity 内部从 SecurityContext 读取该 Principal（语义与 spec
 * "sender_name 从 SecurityContext 的 InternalAccountPrincipal 获取"一致）。</p>
 */
public interface CurrentActorService {

    /** 当前内部账号信息；非内部账号认证（业主/未认证）返回 empty。 */
    Optional<InternalActor> currentInternalActor();

    /** 契约可用的当前内部账号展示信息（不含敏感字段）。 */
    record InternalActor(UUID accountId, String displayName, List<String> roles) {
    }
}