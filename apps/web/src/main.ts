import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import '@/shared/api/http'
import '@/shared/styles/tokens.css'
import 'element-plus/dist/index.css'
import '@/shared/styles/theme.css'
import '@fontsource/inter/latin-400.css'
import '@fontsource/inter/latin-500.css'
import '@fontsource/inter/latin-600.css'
import '@fontsource/inter-tight/latin-500.css'
import '@fontsource/inter-tight/latin-600.css'

const app = createApp(App)
app.use(createPinia())
app.use(router)
app.mount('#app')
