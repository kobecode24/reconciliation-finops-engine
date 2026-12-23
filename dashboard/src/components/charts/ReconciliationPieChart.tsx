import { PieChart, Pie, Cell, ResponsiveContainer, Tooltip, Legend } from 'recharts'

interface ReconciliationPieChartProps {
    matched: number
    unmatched: number
    discrepancy: number
}

const COLORS = {
    matched: 'hsl(152, 69%, 46%)',
    unmatched: 'hsl(215, 20%, 55%)',
    discrepancy: 'hsl(0, 84%, 60%)',
}

export function ReconciliationPieChart({
    matched,
    unmatched,
    discrepancy,
}: ReconciliationPieChartProps) {
    const data = [
        { name: 'Matched', value: matched, color: COLORS.matched },
        { name: 'Unmatched', value: unmatched, color: COLORS.unmatched },
        { name: 'Discrepancy', value: discrepancy, color: COLORS.discrepancy },
    ].filter((d) => d.value > 0)

    const total = matched + unmatched + discrepancy

    if (total === 0) {
        return (
            <div className="flex h-full items-center justify-center text-sm text-muted-foreground">
                No reconciliation data yet
            </div>
        )
    }

    return (
        <ResponsiveContainer width="100%" height="100%">
            <PieChart>
                <Pie
                    data={data}
                    cx="50%"
                    cy="50%"
                    innerRadius="55%"
                    outerRadius="80%"
                    paddingAngle={3}
                    dataKey="value"
                    strokeWidth={0}
                    isAnimationActive={false}
                >
                    {data.map((entry, index) => (
                        <Cell key={`cell-${index}`} fill={entry.color} />
                    ))}
                </Pie>
                <Tooltip
                    contentStyle={{
                        backgroundColor: 'hsl(222, 30%, 12%)',
                        border: '1px solid hsl(222, 20%, 18%)',
                        borderRadius: '8px',
                        color: 'hsl(210, 40%, 98%)',
                        fontSize: '12px',
                    }}
                />
                <Legend
                    verticalAlign="bottom"
                    height={36}
                    formatter={(value) => (
                        <span className="text-xs text-muted-foreground">{value}</span>
                    )}
                />
            </PieChart>
        </ResponsiveContainer>
    )
}
