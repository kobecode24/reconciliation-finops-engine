import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import '@fontsource-variable/archivo/wght.css'
import App from './App'
import './index.css'
import { reloadWhenFilesAreGone } from './lib/newVersion'
import { useStore } from './store/useStore'

reloadWhenFilesAreGone()

document.documentElement.classList.toggle('dark', useStore.getState().theme === 'dark')

createRoot(document.getElementById('root')!).render(
    <StrictMode>
        <App />
    </StrictMode>,
)
