/** Records what a browser shows as a video: only the frames that changed, waiting times faster, preparations left out. */
import { execFileSync } from 'node:child_process'
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'

export const WIDTH = 1440, HEIGHT = 810

export class Film {
    frames = []
    speeds = [{ at: 0, speed: Infinity }]

    constructor(folder) {
        this.folder = folder
        rmSync(folder, { recursive: true, force: true })
        mkdirSync(folder, { recursive: true })
    }

    /** From now on this page is what one sees. */
    async follow(page) {
        await this.stop?.()
        const session = await page.context().newCDPSession(page)
        session.on('Page.screencastFrame', ({ data, sessionId }) => {
            const file = `${this.folder}/${String(this.frames.length).padStart(6, '0')}.jpg`
            writeFileSync(file, Buffer.from(data, 'base64'))
            this.frames.push({ file, at: Date.now() / 1000 })
            session.send('Page.screencastFrameAck', { sessionId }).catch(() => { /* the page is closed */ })
        })
        await session.send('Page.startScreencast', { format: 'jpeg', quality: 92, maxWidth: WIDTH, maxHeight: HEIGHT })
        this.stop = () => session.detach().catch(() => { /* the page is closed */ })
    }

    /** 1 as it is, 8 eight times as fast, Infinity: not in the video. */
    speed(speed) { this.speeds.push({ at: Date.now() / 1000, speed }) }

    /** The second of the video that shows a moment. */
    place(moment) {
        return this.speeds.reduce((sum, { at, speed }, i) => {
            const end = Math.min(moment, this.speeds[i + 1]?.at ?? Infinity)
            return end > at ? sum + (end - at) / speed : sum
        }, 0)
    }

    async save(video, poster, posterAt) {
        await this.stop?.()
        const end = this.place(Date.now() / 1000)
        const shown = []
        // The last frame at a place wins, and nobody needs more than 30 in a second
        for (const { file, at } of this.frames) {
            const place = this.place(at)
            if (shown.length && place - shown.at(-1).place < 1 / 30) shown.at(-1).file = file
            else shown.push({ file, place })
        }
        const list = shown.map(({ file, place }, i) => `file '${file}'\nduration ${((shown[i + 1]?.place ?? end) - place).toFixed(3)}`)
        writeFileSync(`${this.folder}/list.txt`, `ffconcat version 1.0\n${list.join('\n')}\nfile '${shown.at(-1).file}'\n`)
        const ffmpeg = (...args) => execFileSync('ffmpeg', ['-y', '-loglevel', 'error', ...args], { stdio: 'inherit' })
        ffmpeg('-f', 'concat', '-safe', '0', '-i', `${this.folder}/list.txt`, '-vf', `fps=30,scale=${WIDTH}:${HEIGHT}`,
            '-c:v', 'libx264', '-preset', 'slow', '-crf', '25', '-tune', 'animation', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', video)
        ffmpeg('-ss', String(this.place(posterAt)), '-i', video, '-frames:v', '1', poster)
        return end
    }
}
