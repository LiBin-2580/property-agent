# Picomatch 安全回补

仓库维护两份私有的 `@property-agent/picomatch-compat` 本地分支，分别基于 npm 发布的 picomatch 2.3.2 和 4.0.7。两条依赖线保留各自的主版本、导出接口和 MIT 许可证，调用方仍从 `picomatch` 解析模块。归档保留原始包名、版本和 SHA-512 来源。相关公告见 [OSV](https://api.osv.dev/v1/vulns/GHSA-fc5q-39xc-vjpf)。

补丁在编译重复 extglob 时检查解析后的通配符 token。含星号通配符的单分支会进入已有的安全改写或字面量回退，避免生成嵌套无界重复。此检查也在关闭普通 extglob 递归限制时生效。转义的字面星号、字符类中的星号和普通 glob 保持原有语义。上游 [4.x 修复](https://github.com/micromatch/picomatch/pull/237) 和 [2.x 修复](https://github.com/micromatch/picomatch/pull/246) 截至 2026-11-18 尚未发布。

在仓库根目录用 Node 22 执行 `node scripts/prepare-picomatch-compat.mjs` 重建。脚本校验官方归档，只修改 `lib/parse.js` 和包元数据，核对重新打包的成员和文件内容，再更新锁文件中对应的包身份、归档路径及实际 SHA-512。执行 `npm ci` 后，`npm run test:build-compat` 检查两条已安装版本线、锁文件来源、解析器行为和普通 glob 兼容性。

OSV 2.5.0 会按包名和版本匹配公开公告，同名的本地回补也会匹配上游版本范围。锁文件记录实际安装的私有分支，扫描规则沿用原配置。本地代码的回补证据包括归档内容、完整性和行为回归。维护时继续跟踪上游公告，收到官方修复版后分别迁回各自的依赖线并复跑全量门禁。
