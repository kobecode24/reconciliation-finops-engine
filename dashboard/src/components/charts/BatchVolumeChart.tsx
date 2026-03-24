import {
    AreaChart,
    Area,
    XAxis,
    YAxis,
    CartesianGrid,
    Tooltip,
    ResponsiveContainer,
} from 'recharts'

interface BatchVolumeChartProps {
    data: { date: string; batches: number; records: number }[]
}

export function BatchVolumeChart({ data }: BatchVolumeChartProps) {
    if (!data || data.length === 0) {
        return (
            <div className="flex h-full items-center justify-center text-sm text-muted-foreground">
                No batch volume data yet
            </div>
        )
    }

    return (
        <ResponsiveContainer width="100%" height="100%">
            <AreaChart data={data} margin={{ top: 5, right: 10, left: -10, bottom: 0 }}>
                <defs>
                    <linearGradient id="batchGradient" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="5%" stopColor="hsl(210, 100%, 56%)" stopOpacity={0.3} />
                        <stop offset="95%" stopColor="hsl(210, 100%, 56%)" stopOpacity={0} />
                    </linearGradient>
                    <linearGradient id="recordGradient" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="5%" stopColor="hsl(152, 69%, 46%)" stopOpacity={0.3} />
                        <stop offset="95%" stopColor="hsl(152, 69%, 46%)" stopOpacity={0} />
                    </linearGradient>
                </defs>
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
                <Area
                    type="monotone"
                    dataKey="batches"
                    stroke="hsl(210, 100%, 56%)"
                    fill="url(#batchGradient)"
                    strokeWidth={2}
                    name="Batches"
                />
                <Area
                    type="monotone"
                    dataKey="records"
                    stroke="hsl(152, 69%, 46%)"
                    fill="url(#recordGradient)"
                    strokeWidth={2}
                    name="Records (÷100)"
                />
            </AreaChart>
        </ResponsiveContainer>
    )
}
