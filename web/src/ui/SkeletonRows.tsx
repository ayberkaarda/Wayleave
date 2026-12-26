/** Rows of the size of the real ones, so nothing moves when those arrive. */
export function SkeletonRows({ rows, columns }: { rows: number; columns: number }) {
  return Array.from({ length: rows }, (_, row) => (
    <tr key={row} aria-hidden="true">
      {Array.from({ length: columns }, (_, column) => (
        <td key={column}>
          <span
            className="skeleton"
            style={{ width: `${70 - ((row + column) % 3) * 15}%`, margin: '0.375rem 0' }}
          />
        </td>
      ))}
    </tr>
  ));
}
