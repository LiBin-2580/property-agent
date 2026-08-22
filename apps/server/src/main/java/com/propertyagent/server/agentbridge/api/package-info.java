/**
 * agentbridge 模块对外暴露的 API 接口（@NamedInterface）。
 *
 * <p>本包下的接口可供其他模块通过 Application Service 调用，
 * 禁止直接访问 Repository 或领域对象（编码约定 §2.2）。</p>
 */
@org.springframework.modulith.NamedInterface("api")
package com.propertyagent.server.agentbridge.api;
