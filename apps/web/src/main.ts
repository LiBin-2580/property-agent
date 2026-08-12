import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import '@/shared/styles/tokens.css'
import 'element-plus/dist/index.css'

const app = createApp(App)
app.use(createPinia())
app.use(router)
app.mount('#app')

// CI 破坏样本（P002-M1-5 阻塞语义验证用，验证后立即移除）
const breakCiUnused: string = 'will-fail-lint'
