/** Records what a browser shows as a video: only the frames that changed, waiting times faster, preparations left out. */
import { execFileSync } from 'node:child_process'
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'

export const WIDTH = 1440, HEIGHT = 810

const ffmpeg = (...args) => execFileSync('ffmpeg', ['-y', '-loglevel', 'error', ...args], { stdio: 'inherit' })

/** One video out of several, without changing them. */
export function join(videos, result) {
    const list = `${result}.txt`
    writeFileSync(list, `ffconcat version 1.0\n${videos.map(video => `file '${video}'`).join('\n')}\n`)
    ffmpeg('-f', 'concat', '-safe', '0', '-i', list, '-c', 'copy', '-movflags', '+faststart', result)
    rmSync(list)
    return Number(execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', result]))
}

/** A moving picture for the README, because GitHub does not play a video from a repository: one frame of every five seconds. */
export function preview(video, result) {
    ffmpeg('-i', video, '-filter_complex', 'fps=1/5,setpts=1.5*N/TB,scale=1000:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=128[colors];'
        + '[b][colors]paletteuse=dither=none:diff_mode=rectangle', '-r', '2', result)
}

export class Film {
    frames = []
    speeds = [{ at: 0, speed: Infinity }]

    /** A new folder that only we can open. */
    constructor(name) {
        this.folder = mkdtempSync(`${tmpdir()}/finops-tour-${name}-`)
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

    /** Writes the video, and a picture of one moment. Returns its length in seconds. */
    async save(video, picture, moment) {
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
        ffmpeg('-f', 'concat', '-safe', '0', '-i', `${this.folder}/list.txt`, '-vf', `fps=30,scale=${WIDTH}:${HEIGHT}`,
            '-c:v', 'libx264', '-preset', 'slow', '-crf', '25', '-tune', 'animation', '-pix_fmt', 'yuv420p', video)
        ffmpeg('-ss', String(Math.min(this.place(moment), end - 0.1)), '-i', video, '-frames:v', '1', picture)
        rmSync(this.folder, { recursive: true })
        return end
    }
}
