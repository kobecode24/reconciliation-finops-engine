export const randomIntBetween = (min, max) => min + Math.floor(Math.random() * (max - min + 1))
export const randomItem = (items) => items[Math.floor(Math.random() * items.length)]
