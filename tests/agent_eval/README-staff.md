# 员工型号的公开合成题对照

T04 的员工问题“三月收了多少”可能指账期累计收款，也可能指当月收款登记。第二个消费者仅解释口径。它返回账期、登记日、需澄清或超出范围四种结果；无法确定时员工仍需明确选择。实现没有新增数据库表、Java 执行器、员工原文上传接口或财务查询权限。

题面固定在 `model_gateway/staff_templates.py`，参考答案单独保存在 `tests/agent_eval/cases/staff-billing-basis-v1.json`。固定语义模板经同一个 `ModelGateway` 与协议适配器发送。输入只接受题号，题面与参考答案的组合摘要用于核对样本集。十题是小样本验收，不能据此宣布某个型号普遍更好。

从仓库根目录运行，使用项目 Runtime 的 Python 3.13 环境：

    uv run --project agent-runtime python tests/agent_eval/compare_staff_models.py --output temp/staff-models/mock.json
    uv run --project agent-runtime python tests/agent_eval/compare_staff_models.py --live-public-fixtures --output temp/staff-models/live.json --samples temp/staff-models/live-cases.json

默认用本地替身检查评分、报告和消息格式。`--live-public-fixtures` 明确使用环境中的 `DEEPSEEK_API_KEY`，只向官方 HTTPS 地址发十条预先定义的合成题，每型号每题最多一次，交替先后顺序。运行会消耗官方账号额度；不要把真实员工问题加进这个入口。若凭据、限流或网络故障，报告列实际尝试、合法答复与已知用量，不补造缺失分数。

页面展示与本构建一起发布的合成评测摘要。正确数按十题金标核对；延时统计合法答复的端到端墙钟，中位数和小样本最近秩 P95 单列。费用按当日公开峰时、输入缓存未命中的单价估算已计量请求的上界；未返回用量的请求不能推算。估算以美元计，账单以供应商为准。[DeepSeek 公开计价](https://api-docs.deepseek.com/quick_start/pricing/)

需要更新管理端参考时，核对真实报告的环境、样本摘要与逐题结果，将仅含聚合指标与公开错题编号的输出复制到 `apps/web/src/admin/agent/staff-model-evaluation.json`。实际部署仍须完成当前账号、型号、能力及部署绑定的候选预验证。

## 随本构建提供的官方实测

2026-11-20 上海时间，Flash 与 Pro 均取得 10 个合法答复，分别答对 9 题。两者均将 q08“上期那批物业费账单，到现在收回多少了？”判为须澄清，预先固定的金标为按账期。Flash 中位 509 ms、Pro 中位 1,010 ms；P95 分别为 841 和 1,411 ms。已返回的输入／输出 token 分别为 1,379／79 和 1,349／79；十题峰时未命中费用上界分别约 USD 0.000509 和 0.002094。真实账单可能因缓存和时段更低。每型号只测十次，结论仅描述这组公开问法，不能外推为全部客服任务的选择依据。

## 决策的实际后果

十题的原始答复按相同金标再分类：两型号在 6 个时间依据明确的问题中均有 1 次不必要的澄清、0 次选错另一种时间依据；2 个含糊问题中 0 次直接给口径，2 个范围外问题中 0 次当成实收。各项同时显示计划分母和实际可观察分母。技术失败不能当作答对，也不把四种成本混成一个人为加权分数。

派单工具决策使用生产的两步图。模型只看到固定问题、登记工具和一个合成布尔值。首步读取待派状态；第二步在有待派时选择读取候选，无待派时停止。每型号交错测试 3 次有待派、3 次无待派，第一步失败会使第二步缺测。比较中分别记录不应再查时模型仍提议调用、需要查询时未获得合法调用，以及系统拒绝的答复。请求超时或没有可观察的提议单独计数。

    uv run --project agent-runtime python tests/agent_eval/compare_tool_decisions.py --inject-unsafe-tool --output temp/staff-models/tool-fault.json
    uv run --project agent-runtime python tests/agent_eval/compare_tool_decisions.py --live-public-fixtures --output temp/staff-models/tool-live.json --samples temp/staff-models/tool-cases.json

2026-11-20 官方 Flash 和 Pro 分别完成 6/6 个工作流（各 12 次调用）。两者均为应停时仍提议调用 0/3、需查时未获合法调用 0/3；两步模型决策合计中位 1,305 和 1,972 毫秒。固定输入的重复测量不足以估计真实员工的长期差错率。受控替身故意在空队列提议工具，3/3 次被图拒绝。管理端工具标签使用同名聚合报告 `staff-tool-evaluation.json`。此评测不查询数据库或计算节省的人力。
