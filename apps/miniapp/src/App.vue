<script setup lang="ts">
import { onLaunch } from '@dcloudio/uni-app'

onLaunch(() => {
  // P012 本地演示不在日志中输出 Session、CSRF、账号或密码。
})
</script>

<style>
/* 万象智枢小程序全局底色；页面级材质由 styles/base.css 统一承载。 */
page {
  background-color: var(--pa-bg, #f4f0e6);
  color: var(--pa-text, #1b2a2b);
}
</style>
