export function formatearMetodoCobro(metodo: any): string {
  if (!metodo) return 'Efectivo';
  const m = String(metodo).toUpperCase();
  if (m.includes('EFECTIVO') || m.includes('CONTRAENTREGA')) return 'Efectivo';
  if (m.includes('YAPE') || m.includes('PLIN')) return 'Yape';
  if (m.includes('MERCADO') || m.includes('TARJETA') || m.includes('POS')) return 'Mercado Pago';
  return String(metodo);
}

export function claseMetodoCobro(metodo: any): string {
  if (!metodo) return 'bg-emerald-500/20 text-emerald-300 border border-emerald-500/30';
  const m = String(metodo).toUpperCase();
  if (m.includes('EFECTIVO') || m.includes('CONTRAENTREGA')) {
    return 'bg-emerald-500/20 text-emerald-300 border border-emerald-500/30';
  }
  if (m.includes('YAPE') || m.includes('PLIN')) {
    return 'bg-purple-500/20 text-purple-300 border border-purple-500/30';
  }
  if (m.includes('MERCADO') || m.includes('TARJETA') || m.includes('POS')) {
    return 'bg-cyan-500/20 text-cyan-300 border border-cyan-500/30';
  }
  return 'bg-slate-500/20 text-slate-300 border border-slate-500/30';
}
