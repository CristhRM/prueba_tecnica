-- Cuentas iniciales (enunciado 4.1). Acumulado exento correspondiente a noviembre de 2026.
INSERT INTO cuentas (id, titular_documento, tipo, estado, saldo_disponible, exenta_gmf, acumulado_exento_mes,
                     mes_acumulado, tope_diario, acumulado_dia, dia_acumulado) VALUES
    ('1001-2233-01', 'CC 1094887321',   'AHORROS',   'ACTIVA',    4500000.00,   TRUE,  17200000.00, '2026-11', 10000000.00,  0, DATE '2026-11-01'),
    ('1001-2233-02', 'CC 1094887321',   'CORRIENTE', 'ACTIVA',    1000000.00,   FALSE, 0.00,        '2026-11', 10000000.00,  0, DATE '2026-11-01'),
    ('1001-4410-07', 'CC 41922310',     'AHORROS',   'BLOQUEADA', 2500000.00,   TRUE,  0.00,        '2026-11', 5000000.00,   0, DATE '2026-11-01'),
    ('1001-5521-11', 'CC 1053776902',   'AHORROS',   'ACTIVA',    800000.00,    TRUE,  3500000.00,  '2026-11', 5000000.00,   0, DATE '2026-11-01'),
    ('1001-6630-04', 'CE 778812',       'CORRIENTE', 'ACTIVA',    55000000.00,  FALSE, 0.00,        '2026-11', 50000000.00,  0, DATE '2026-11-01'),
    ('1001-7700-90', 'NIT 900488123-4', 'RECAUDO',   'ACTIVA',    912345678.55, FALSE, 0.00,        '2026-11', 500000000.00, 0, DATE '2026-11-01'),
    ('1001-8812-15', 'CC 1094001777',   'AHORROS',   'ACTIVA',    15000.50,     TRUE,  0.00,        '2026-11', 2000000.00,   0, DATE '2026-11-01'),
    ('1001-9034-22', 'CC 52110998',     'AHORROS',   'ACTIVA',    9800000.00,   TRUE,  17500000.00, '2026-11', 10000000.00,  0, DATE '2026-11-01')
ON CONFLICT (id) DO NOTHING;
