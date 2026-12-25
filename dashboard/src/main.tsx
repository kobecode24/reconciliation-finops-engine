import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import '@fontsource-variable/archivo/wght.css'
import App from './App'
import './index.css'
import { useStore } from './store/useStore'

document.documentElement.classList.toggle('dark', useStore.getState().theme === 'dark')

createRoot(document.getElementById('root')!).render(
    <StrictMode>
        <App />
    </StrictMode>,
)
