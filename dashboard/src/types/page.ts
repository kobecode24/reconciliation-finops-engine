/** Page format of the backend services (Spring Data, PageSerializationMode.VIA_DTO) */
export interface Page<T> {
    content: T[]
    page: {
        size: number
        number: number
        totalElements: number
        totalPages: number
    }
}
