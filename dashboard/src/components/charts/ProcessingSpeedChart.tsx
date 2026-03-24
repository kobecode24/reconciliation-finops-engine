import {
    BarChart,
    Bar,
    XAxis,
    YAxis,
    CartesianGrid,
    Tooltip,
    ResponsiveContainer,
} from 'recharts'

interface ProcessingSpeedChartProps {
    data: { date: string; avgMs: number }[]
}

export function ProcessingSpeedChart({ data }: ProcessingSpeedChartProps) {
    if (!data || data.length === 0) {
        return (
            <div className="flex h-full items-center justify-center text-sm text-muted-foreground">
                No processing data yet
            </div>
        )
    }

    return (
        <ResponsiveContainer width="100%" height="100%">
            <BarChart data={data} margin={{ top: 5, right: 10, left: -10, bottom: 0 }}>
                <CartesianGrid strokeDasharray="3 3" stroke="hsl(222, 20%, 18%)" />
                <XAxis
                    dataKey="date"
                    tick={{ fontSize: 11, fill: 'hsl(215, 20%, 55%)' }}
                    tickLine={false}
                    axisLine={{ stroke: 'hsl(222, 20%, 18%)' }}
                />
                <YAxis
                    tick={{ fontSize: 11, fill: 'hsl(215, 20%, 55%)' }}
                    tickLine={false}
                    axisLine={false}
                    label={{
                        value: 'ms',
                        position: 'insideTopLeft',
                        offset: 10,
                        style: { fontSize: 10, fill: 'hsl(215, 20%, 55%)' },
                    }}
                />
                <Tooltip
                    contentStyle={{
                        backgroundColor: 'hsl(222, 30%, 12%)',
                        border: '1px solid hsl(222, 20%, 18%)',
                        borderRadius: '8px',
                        color: 'hsl(210, 40%, 98%)',
                        fontSize: '12px',
                    }}
                />
                <Bar
                    dataKey="avgMs"
                    fill="hsl(38, 92%, 50%)"
                    radius={[4, 4, 0, 0]}
                    maxBarSize={40}
                    name="Avg Processing Time"
                />
            </BarChart>
        </ResponsiveContainer>
    )
}
