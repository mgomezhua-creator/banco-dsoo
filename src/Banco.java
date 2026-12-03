import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/*
Laboratorio Final: DSOO(Lab F)
Docente: EDWAR ABRIL SAIRE PERALTA
Integrantes: MELANY YARITZA GOMEZ HUAMAN / KAROL ESTEFANY MAMANI CUBA

Banco con persistencia en MySQL mediante JDBC (la BD es la fuente de verdad).
 - Toda modificacion usa PreparedStatement; las de varios pasos van en una transaccion SQL.
 - Tras modificar, recargar() relee la BD y reconstruye los objetos del modelo.
 - El saldo lo actualiza MySQL: UPDATE cuenta SET saldo = saldo + ? WHERE ... AND saldo + ? >= 0
 - Los errores se lanzan como IllegalArgumentException (los paneles ya los muestran).
Secciones:  [KAROL] usuarios, clientes, empleados   [MELANY] cuentas, operaciones, transacciones, consultas
*/
public class Banco {

    private static final DateTimeFormatter FMT_FECHA =
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter FMT_HORA = DateTimeFormatter.ofPattern("HH:mm");

    private final LinkedList<Cliente> clientes = new LinkedList<>();
    private final ArrayList<Empleado> empleados = new ArrayList<>();
    private final LinkedList<Cuenta> cuentas = new LinkedList<>();
    private final ArrayList<Usuario> usuarios = new ArrayList<>();

    public Banco() {
        recargar();
    }

    // =====================================================================
    //  INFRAESTRUCTURA JDBC (compartida)
    // =====================================================================

    @FunctionalInterface
    private interface Trabajo {
        void ejecutar(Connection con) throws SQLException;
    }

    /** Ejecuta el trabajo con commit si sale bien o rollback si falla, y luego recarga los datos. */
    private void enTransaccion(Trabajo trabajo) {
        try (Connection con = ConexionBD.getConnection()) {
            con.setAutoCommit(false);
            try {
                trabajo.ejecutar(con);
                con.commit();
            } catch (SQLException | RuntimeException ex) {
                con.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw errorBD(ex);
        }
        recargar();
    }

    private static IllegalArgumentException errorBD(SQLException ex) {
        switch (ex.getErrorCode()) {
            case 1062:
                return new IllegalArgumentException("Ya existe un registro con ese dato (código, DNI o número repetido).");
            case 1451:
                return new IllegalArgumentException("No se puede eliminar: tiene registros relacionados.");
            case 1452:
                return new IllegalArgumentException("Referencia inválida: el dato relacionado no existe.");
            default:
                return new IllegalArgumentException("Error de base de datos: " + ex.getMessage());
        }
    }

    /** Vuelve a leer TODA la base y reconstruye los objetos del modelo. */
    private void recargar() {
        try (Connection con = ConexionBD.getConnection()) {
            clientes.clear();
            empleados.clear();
            cuentas.clear();

            Map<String, Cliente> porDni = new HashMap<>();
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT codigo_cliente, nombre, dni, direccion, telefono FROM cliente ORDER BY codigo_cliente");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Cliente c = new Cliente(rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5));
                    clientes.add(c);
                    porDni.put(c.getDni(), c);
                }
            }

            Map<String, Empleado> porCodigo = new HashMap<>();
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT codigo_empleado, cargo, nombre, dni, direccion, telefono FROM empleado ORDER BY codigo_empleado");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Empleado e = new Empleado(rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6));
                    empleados.add(e);
                    porCodigo.put(e.getCodigoEmpleado(), e);
                }
            }

            Map<String, Cuenta> porNumero = new HashMap<>();
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT numero_cuenta, tipo, saldo, dni_cliente FROM cuenta ORDER BY numero_cuenta");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Cliente titular = porDni.get(rs.getString(4));
                    Cuenta cu = new Cuenta(rs.getString(1), rs.getString(2), rs.getDouble(3), titular);
                    cuentas.add(cu);
                    titular.agregarCuenta(cu);
                    porNumero.put(cu.getNumeroCuenta(), cu);
                }
            }

            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT id_transaccion, numero_cuenta, tipo, monto, fecha, hora, codigo_empleado FROM transaccion "
                    + "ORDER BY STR_TO_DATE(fecha, '%d/%m/%Y'), hora, LENGTH(id_transaccion), id_transaccion");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Cuenta cu = porNumero.get(rs.getString(2));
                    Empleado emp = rs.getString(7) == null ? null : porCodigo.get(rs.getString(7));
                    Transaccion t = Transaccion.DEPOSITO.equals(rs.getString(3))
                            ? new Deposito(rs.getString(1), rs.getDouble(4), rs.getString(5), rs.getString(6), emp)
                            : new Retiro(rs.getString(1), rs.getDouble(4), rs.getString(5), rs.getString(6), emp);
                    cu.registrarMovimiento(t);
                    if (emp != null) emp.agregarTransaccion(t);
                }
            }
        } catch (SQLException ex) {
            throw new IllegalArgumentException("No se pudo conectar con la base de datos 'banco'. "
                    + "Verifique que MySQL esté encendido y que ejecutó banco.sql. Detalle: " + ex.getMessage());
        }
    }

    // =====================================================================
    //  [KAROL] USUARIOS
    // =====================================================================

    public boolean agregarUsuario(Usuario u) {
        if (u == null) return false;
        String rol = rolDe(u);
        try (Connection con = ConexionBD.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO usuario (nombre_usuario, contrasena, rol, estado) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, u.getNombreUsuario());
            ps.setString(2, u.getContrasena());
            ps.setString(3, rol);
            ps.setBoolean(4, u.isEstado());
            ps.executeUpdate();
            return true;
        } catch (SQLException ex) {
            if (ex.getErrorCode() == 1062) return false;
            throw errorBD(ex);
        }
    }

    public Usuario buscarUsuario(String nombreUsuario) {
        for (Usuario u : leerUsuarios()) {
            if (u.getNombreUsuario().equals(nombreUsuario)) return u;
        }
        return null;
    }

    public Usuario autenticar(String user, String pass) {
        Usuario u = buscarUsuario(user);
        return (u != null && u.login(user, pass)) ? u : null;
    }

    public boolean eliminarUsuario(String nombreUsuario) {
        try (Connection con = ConexionBD.getConnection();
             PreparedStatement ps = con.prepareStatement("DELETE FROM usuario WHERE nombre_usuario = ?")) {
            ps.setString(1, nombreUsuario);
            return ps.executeUpdate() > 0;
        } catch (SQLException ex) {
            throw errorBD(ex);
        }
    }

    public boolean cambiarEstadoUsuario(String nombreUsuario, boolean nuevoEstado) {
        try (Connection con = ConexionBD.getConnection();
             PreparedStatement ps = con.prepareStatement("UPDATE usuario SET estado = ? WHERE nombre_usuario = ?")) {
            ps.setBoolean(1, nuevoEstado);
            ps.setString(2, nombreUsuario);
            return ps.executeUpdate() > 0;
        } catch (SQLException ex) {
            throw errorBD(ex);
        }
    }

    public ArrayList<Usuario> getUsuarios() {
        usuarios.clear();
        usuarios.addAll(leerUsuarios());
        return usuarios;
    }

    private List<Usuario> leerUsuarios() {
        List<Usuario> lista = new ArrayList<>();
        try (Connection con = ConexionBD.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT nombre_usuario, contrasena, rol, estado FROM usuario ORDER BY nombre_usuario");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String nombre = rs.getString(1);
                String clave = rs.getString(2);
                boolean activo = rs.getBoolean(4);
                switch (rs.getString(3)) {
                    case "ADMINISTRADOR": lista.add(new UsuarioAdministrador(nombre, clave, activo)); break;
                    case "EMPLEADO":      lista.add(new UsuarioEmpleado(nombre, clave, activo)); break;
                    default:              lista.add(new UsuarioCliente(nombre, clave, activo)); break;
                }
            }
        } catch (SQLException ex) {
            throw errorBD(ex);
        }
        return lista;
    }

    private static String rolDe(Usuario u) {
        if (u instanceof UsuarioAdministrador) return "ADMINISTRADOR";
        if (u instanceof UsuarioEmpleado) return "EMPLEADO";
        return "CLIENTE";
    }

    // =====================================================================
    //  [KAROL] CLIENTES
    // =====================================================================

    public void registrarCliente(String cod, String nombre, String dni, String dir, String tel) {
        Cliente nuevo = new Cliente(cod, nombre, dni, dir, tel);
        if (buscarClientePorCodigo(nuevo.getCodigoCliente()) != null) {
            throw new IllegalArgumentException("Ya existe un cliente con ese código.");
        }
        if (buscarCliente(nuevo.getDni()) != null) {
            throw new IllegalArgumentException("Ya existe un cliente con ese DNI.");
        }
        enTransaccion(con -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO cliente (codigo_cliente, nombre, dni, direccion, telefono) VALUES (?, ?, ?, ?, ?)")) {
                ps.setString(1, nuevo.getCodigoCliente());
                ps.setString(2, nuevo.getNombre());
                ps.setString(3, nuevo.getDni());
                ps.setString(4, nuevo.getDireccion());
                ps.setString(5, nuevo.getTelefono());
                ps.executeUpdate();
            }
        });
    }

    public void editarCliente(String dniActual, String nombre, String nuevoDni, String dir, String tel) {
        Cliente c = buscarCliente(dniActual);
        if (c == null) {
            throw new IllegalArgumentException("Cliente no encontrado.");
        }
        Cliente datos = new Cliente(c.getCodigoCliente(), nombre, nuevoDni, dir, tel);
        if (!texto(dniActual).equals(datos.getDni()) && buscarCliente(datos.getDni()) != null) {
            throw new IllegalArgumentException("Ya existe otro cliente con ese DNI.");
        }
        enTransaccion(con -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE cliente SET nombre = ?, dni = ?, direccion = ?, telefono = ? WHERE codigo_cliente = ?")) {
                ps.setString(1, datos.getNombre());
                ps.setString(2, datos.getDni());
                ps.setString(3, datos.getDireccion());
                ps.setString(4, datos.getTelefono());
                ps.setString(5, c.getCodigoCliente());
                ps.executeUpdate();
            }
        });
    }

    public void eliminarCliente(String dni) {
        Cliente c = buscarCliente(dni);
        if (c == null) {
            throw new IllegalArgumentException("Cliente no encontrado.");
        }
        enTransaccion(con -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT numero_cuenta, saldo FROM cuenta WHERE dni_cliente = ? AND saldo > 0 LIMIT 1")) {
                ps.setString(1, c.getDni());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        throw new IllegalArgumentException("No se puede eliminar: la cuenta " + rs.getString(1)
                                + " aún tiene saldo (S/. " + formato(rs.getDouble(2)) + "). Retire el dinero primero.");
                    }
                }
            }
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM cuenta WHERE dni_cliente = ?")) {
                ps.setString(1, c.getDni());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM cliente WHERE codigo_cliente = ?")) {
                ps.setString(1, c.getCodigoCliente());
                ps.executeUpdate();
            }
        });
    }

    public List<Cliente> getClientes() {
        return Collections.unmodifiableList(clientes);
    }

    public Cliente buscarCliente(String dni) {
        String clave = texto(dni);
        for (Cliente c : clientes) {
            if (c.getDni().equals(clave)) return c;
        }
        return null;
    }

    public Cliente buscarClientePorCodigo(String codigo) {
        String clave = texto(codigo);
        for (Cliente c : clientes) {
            if (c.getCodigoCliente().equals(clave)) return c;
        }
        return null;
    }

    // =====================================================================
    //  [KAROL] EMPLEADOS
    // =====================================================================

    public void registrarEmpleado(String cod, String cargo, String nombre, String dni, String dir, String tel) {
        Empleado nuevo = new Empleado(cod, cargo, nombre, dni, dir, tel);
        if (buscarEmpleado(nuevo.getCodigoEmpleado()) != null) {
            throw new IllegalArgumentException("Ya existe un empleado con ese código.");
        }
        if (buscarEmpleadoPorDni(nuevo.getDni()) != null) {
            throw new IllegalArgumentException("Ya existe un empleado con ese DNI.");
        }
        enTransaccion(con -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO empleado (codigo_empleado, cargo, nombre, dni, direccion, telefono) VALUES (?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, nuevo.getCodigoEmpleado());
                ps.setString(2, nuevo.getCargo());
                ps.setString(3, nuevo.getNombre());
                ps.setString(4, nuevo.getDni());
                ps.setString(5, nuevo.getDireccion());
                ps.setString(6, nuevo.getTelefono());
                ps.executeUpdate();
            }
        });
    }

    public void editarEmpleado(String cod, String cargo, String nombre, String nuevoDni, String dir, String tel) {
        Empleado e = buscarEmpleado(cod);
        if (e == null) {
            throw new IllegalArgumentException("Empleado no encontrado.");
        }
        Empleado datos = new Empleado(e.getCodigoEmpleado(), cargo, nombre, nuevoDni, dir, tel);
        Empleado otro = buscarEmpleadoPorDni(datos.getDni());
        if (otro != null && otro != e) {
            throw new IllegalArgumentException("Ya existe otro empleado con ese DNI.");
        }
        enTransaccion(con -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE empleado SET cargo = ?, nombre = ?, dni = ?, direccion = ?, telefono = ? WHERE codigo_empleado = ?")) {
                ps.setString(1, datos.getCargo());
                ps.setString(2, datos.getNombre());
                ps.setString(3, datos.getDni());
                ps.setString(4, datos.getDireccion());
                ps.setString(5, datos.getTelefono());
                ps.setString(6, e.getCodigoEmpleado());
                ps.executeUpdate();
            }
        });
    }

    /** Sus transacciones se conservan: la BD pone codigo_empleado = NULL (ON DELETE SET NULL). */
    public void eliminarEmpleado(String cod) {
        Empleado e = buscarEmpleado(cod);
        if (e == null) {
            throw new IllegalArgumentException("Empleado no encontrado.");
        }
        enTransaccion(con -> {
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM empleado WHERE codigo_empleado = ?")) {
                ps.setString(1, e.getCodigoEmpleado());
                ps.executeUpdate();
            }
        });
    }

    public List<Empleado> getEmpleados() {
        return Collections.unmodifiableList(empleados);
    }

    public Empleado buscarEmpleado(String codEmpleado) {
        String clave = texto(codEmpleado);
        for (Empleado e : empleados) {
            if (e.getCodigoEmpleado().equals(clave)) return e;
        }
        return null;
    }

    public Empleado buscarEmpleadoPorDni(String dni) {
        String clave = texto(dni);
        for (Empleado e : empleados) {
            if (e.getDni().equals(clave)) return e;
        }
        return null;
    }

    // =====================================================================
    //  [MELANY] CUENTAS
    // =====================================================================

    public void crearCuenta(String numCuenta, String tipo, double saldoInicial, String dniCliente) {
        Cliente cliente = buscarCliente(dniCliente);
        if (cliente == null) {
            throw new IllegalArgumentException("No existe un cliente registrado con ese DNI.");
        }
        if (!"Ahorro".equals(tipo) && !"Corriente".equals(tipo)) {
            throw new IllegalArgumentException("El tipo de cuenta debe ser Ahorro o Corriente.");
        }
        Cuenta nueva = new Cuenta(numCuenta, tipo, saldoInicial, cliente);
        if (buscarCuenta(nueva.getNumeroCuenta()) != null) {
            throw new IllegalArgumentException("Ya existe una cuenta con ese número.");
        }
        BigDecimal saldo = dinero(saldoInicial);
        enTransaccion(con -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO cuenta (numero_cuenta, tipo, saldo, dni_cliente) VALUES (?, ?, ?, ?)")) {
                ps.setString(1, nueva.getNumeroCuenta());
                ps.setString(2, tipo);
                ps.setBigDecimal(3, saldo);
                ps.setString(4, cliente.getDni());
                ps.executeUpdate();
            }
        });
    }

    public void cerrarCuenta(String numCuenta) {
        Cuenta c = exigirCuenta(numCuenta);
        enTransaccion(con -> {
            BigDecimal saldo = saldoBloqueado(con, c.getNumeroCuenta());
            if (saldo.signum() > 0) {
                throw new IllegalArgumentException("No se puede cerrar: la cuenta tiene saldo (S/. "
                        + formato(saldo.doubleValue()) + "). Retire el dinero primero.");
            }
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM cuenta WHERE numero_cuenta = ?")) {
                ps.setString(1, c.getNumeroCuenta());
                ps.executeUpdate();
            }
        });
    }

    public List<Cuenta> getCuentas() {
        return Collections.unmodifiableList(cuentas);
    }

    public Cuenta buscarCuenta(String numCuenta) {
        String clave = texto(numCuenta);
        for (Cuenta c : cuentas) {
            if (c.getNumeroCuenta().equals(clave)) return c;
        }
        return null;
    }

    // =====================================================================
    //  [MELANY] OPERACIONES
    // =====================================================================

    public void realizarDeposito(String idTrans, String numCuenta, double monto, String fecha, String hora, String codEmpleado) {
        movimiento(Transaccion.DEPOSITO, idTrans, numCuenta, monto, fecha, hora, codEmpleado);
    }

    public void realizarRetiro(String idTrans, String numCuenta, double monto, String fecha, String hora, String codEmpleado) {
        movimiento(Transaccion.RETIRO, idTrans, numCuenta, monto, fecha, hora, codEmpleado);
    }

    private void movimiento(String tipo, String idTrans, String numCuenta, double monto,
                            String fecha, String hora, String codEmpleado) {
        Cuenta cuenta = exigirCuenta(numCuenta);
        BigDecimal m = validarMonto(monto);
        Empleado emp = resolverEmpleado(codEmpleado);
        String f = normalizarFecha(fecha);
        String h = normalizarHora(hora);
        enTransaccion(con -> {
            String id = resolverId(con, idTrans);
            aplicarMovimiento(con, id, tipo, cuenta.getNumeroCuenta(), m, f, h, emp);
        });
    }

    /** Transferencia = Retiro en origen + Deposito en destino, en UNA sola transaccion SQL. */
    public void transferir(String numOrigen, String numDestino, double monto, String fecha, String hora, String codEmpleado) {
        Cuenta origen = exigirCuenta(numOrigen);
        Cuenta destino = exigirCuenta(numDestino);
        if (origen == destino) {
            throw new IllegalArgumentException("La cuenta origen y la cuenta destino deben ser distintas.");
        }
        BigDecimal m = validarMonto(monto);
        Empleado emp = resolverEmpleado(codEmpleado);
        String f = normalizarFecha(fecha);
        String h = normalizarHora(hora);
        enTransaccion(con -> {
            aplicarMovimiento(con, generarId(con), Transaccion.RETIRO, origen.getNumeroCuenta(), m, f, h, emp);
            aplicarMovimiento(con, generarId(con), Transaccion.DEPOSITO, destino.getNumeroCuenta(), m, f, h, emp);
        });
    }

    private void aplicarMovimiento(Connection con, String id, String tipo, String numCuenta, BigDecimal monto,
                                   String fecha, String hora, Empleado emp) throws SQLException {
        BigDecimal delta = Transaccion.DEPOSITO.equals(tipo) ? monto : monto.negate();
        ajustarSaldo(con, numCuenta, delta, tipo);
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO transaccion (id_transaccion, numero_cuenta, tipo, monto, fecha, hora, codigo_empleado) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, id);
            ps.setString(2, numCuenta);
            ps.setString(3, tipo);
            ps.setBigDecimal(4, monto);
            ps.setString(5, fecha);
            ps.setString(6, hora);
            ps.setString(7, emp == null ? null : emp.getCodigoEmpleado());
            ps.executeUpdate();
        }
    }

    /** Suma delta al saldo SOLO si el resultado no es negativo (la condicion la evalua MySQL). */
    private void ajustarSaldo(Connection con, String numCuenta, BigDecimal delta, String tipo) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "UPDATE cuenta SET saldo = saldo + ? WHERE numero_cuenta = ? AND saldo + ? >= 0")) {
            ps.setBigDecimal(1, delta);
            ps.setString(2, numCuenta);
            ps.setBigDecimal(3, delta);
            if (ps.executeUpdate() == 0) {
                throw new IllegalArgumentException("No se pudo procesar el " + tipo.toLowerCase()
                        + ": saldo insuficiente.");
            }
        }
    }

    // =====================================================================
    //  [MELANY] TRANSACCIONES
    // =====================================================================

    public List<Transaccion> listarTransacciones(String numCuenta, String codEmpleado, String tipo) {
        String num = texto(numCuenta);
        String codEmp = texto(codEmpleado);
        if (!codEmp.isEmpty() && buscarEmpleado(codEmp) == null) {
            throw new IllegalArgumentException("No existe un empleado con código " + codEmp + ".");
        }
        List<Cuenta> origen = new ArrayList<>();
        if (num.isEmpty()) {
            origen.addAll(cuentas);
        } else {
            origen.add(exigirCuenta(num));
        }
        List<Transaccion> resultado = new ArrayList<>();
        for (Cuenta c : origen) {
            List<Transaccion> movs = c.getMovimientos();
            for (int i = movs.size() - 1; i >= 0; i--) {
                Transaccion t = movs.get(i);
                if (tipo != null && !tipo.equals(t.getTipo())) continue;
                if (!codEmp.isEmpty()
                        && (t.getEmpleado() == null || !t.getEmpleado().getCodigoEmpleado().equals(codEmp))) continue;
                resultado.add(t);
            }
        }
        return resultado;
    }

    public Transaccion buscarTransaccion(String idTrans) {
        String id = texto(idTrans);
        for (Cuenta c : cuentas) {
            for (Transaccion t : c.getMovimientos()) {
                if (t.getIdTransaccion().equals(id)) return t;
            }
        }
        return null;
    }

    public String numeroCuentaDe(Transaccion t) {
        Cuenta c = cuentaDeTransaccion(t == null ? null : t.getIdTransaccion());
        return c == null ? "-" : c.getNumeroCuenta();
    }

    public void modificarTransaccion(String idTrans, double nuevoMonto, String nuevaFecha, String nuevaHora) {
        Cuenta cuenta = cuentaDeTransaccion(idTrans);
        Transaccion t = buscarTransaccion(idTrans);
        if (cuenta == null || t == null) {
            throw new IllegalArgumentException("Transacción no encontrada.");
        }
        BigDecimal nuevo = validarMonto(nuevoMonto);
        String f = normalizarFecha(nuevaFecha);
        String h = normalizarHora(nuevaHora);
        enTransaccion(con -> {
            BigDecimal viejo = montoBloqueado(con, t.getIdTransaccion());
            BigDecimal diferencia = nuevo.subtract(viejo);
            BigDecimal delta = Transaccion.DEPOSITO.equals(t.getTipo()) ? diferencia : diferencia.negate();
            if (delta.signum() != 0) {
                try {
                    ajustarSaldo(con, cuenta.getNumeroCuenta(), delta, t.getTipo());
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("No se pudo modificar: el saldo resultante sería negativo.");
                }
            }
            try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE transaccion SET monto = ?, fecha = ?, hora = ? WHERE id_transaccion = ?")) {
                ps.setBigDecimal(1, nuevo);
                ps.setString(2, f);
                ps.setString(3, h);
                ps.setString(4, t.getIdTransaccion());
                ps.executeUpdate();
            }
        });
    }

    public void eliminarTransaccion(String idTrans) {
        Cuenta cuenta = cuentaDeTransaccion(idTrans);
        Transaccion t = buscarTransaccion(idTrans);
        if (cuenta == null || t == null) {
            throw new IllegalArgumentException("Transacción no encontrada.");
        }
        enTransaccion(con -> {
            BigDecimal monto = montoBloqueado(con, t.getIdTransaccion());
            BigDecimal delta = Transaccion.DEPOSITO.equals(t.getTipo()) ? monto.negate() : monto;
            try {
                ajustarSaldo(con, cuenta.getNumeroCuenta(), delta, t.getTipo());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("No se puede eliminar: el saldo de la cuenta quedaría negativo.");
            }
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM transaccion WHERE id_transaccion = ?")) {
                ps.setString(1, t.getIdTransaccion());
                ps.executeUpdate();
            }
        });
    }

    // =====================================================================
    //  [MELANY] CONSULTAS (releen la BD antes de responder)
    // =====================================================================

    public String consultarSaldo(String numCuenta) {
        recargar();
        Cuenta c = buscarCuenta(numCuenta);
        if (c != null) {
            return "Cuenta: " + c.getNumeroCuenta() + " (" + c.getTipo() + ")\n"
                 + "Titular: " + c.getCliente().getNombre() + "\n"
                 + "Saldo Actual: S/. " + formato(c.getSaldo());
        }
        return "Cuenta no encontrada.";
    }

    public String mostrarMovimientos(String numCuenta) {
        recargar();
        Cuenta c = buscarCuenta(numCuenta);
        if (c == null) return "Cuenta no encontrada.";

        List<Transaccion> pila = c.getMovimientos();
        if (pila.isEmpty()) return "La cuenta no registra movimientos.";

        StringBuilder sb = new StringBuilder("Historial de Movimientos (Más reciente primero):\n");
        for (int i = pila.size() - 1; i >= 0; i--) {
            sb.append(pila.get(i).toString()).append("\n");
        }
        return sb.toString();
    }

    public String mostrarMovimientosDesde(String numCuenta, String fechaDesde) {
        recargar();
        Cuenta c = buscarCuenta(numCuenta);
        if (c == null) return "Cuenta no encontrada.";
        LocalDate desde = parseFecha(fechaDesde);

        StringBuilder sb = new StringBuilder("Movimientos desde " + desde.format(FMT_FECHA)
                + " hasta " + LocalDate.now().format(FMT_FECHA) + " (más reciente primero):\n");
        List<Transaccion> pila = c.getMovimientos();
        int cantidad = 0;
        for (int i = pila.size() - 1; i >= 0; i--) {
            Transaccion t = pila.get(i);
            if (!parseFecha(t.getFecha()).isBefore(desde)) {
                sb.append(t).append("\n");
                cantidad++;
            }
        }
        if (cantidad == 0) return "No hay movimientos desde " + desde.format(FMT_FECHA) + ".";
        return sb.toString();
    }

    // =====================================================================
    //  Auxiliares privados
    // =====================================================================

    private Cuenta exigirCuenta(String numCuenta) {
        Cuenta c = buscarCuenta(numCuenta);
        if (c == null) {
            throw new IllegalArgumentException("Cuenta no encontrada: " + texto(numCuenta) + ".");
        }
        return c;
    }

    private Cuenta cuentaDeTransaccion(String idTrans) {
        if (idTrans == null) return null;
        String id = texto(idTrans);
        for (Cuenta c : cuentas) {
            for (Transaccion t : c.getMovimientos()) {
                if (t.getIdTransaccion().equals(id)) return c;
            }
        }
        return null;
    }

    private Empleado resolverEmpleado(String cod) {
        if (texto(cod).isEmpty()) return null;
        Empleado e = buscarEmpleado(cod);
        if (e == null) {
            throw new IllegalArgumentException("No existe un empleado con código " + texto(cod) + ".");
        }
        return e;
    }

    private String resolverId(Connection con, String id) throws SQLException {
        if (texto(id).isEmpty()) return generarId(con);
        try (PreparedStatement ps = con.prepareStatement("SELECT 1 FROM transaccion WHERE id_transaccion = ?")) {
            ps.setString(1, texto(id));
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    throw new IllegalArgumentException("Ya existe una transacción con el ID " + texto(id) + ".");
                }
            }
        }
        return texto(id);
    }

    /** Siguiente id T-000N calculado con el maximo que hay en la BD. */
    private String generarId(Connection con) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT COALESCE(MAX(CAST(SUBSTRING(id_transaccion, 3) AS UNSIGNED)), 0) "
                + "FROM transaccion WHERE id_transaccion REGEXP '^T-[0-9]+$'");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return String.format("T-%04d", rs.getLong(1) + 1);
        }
    }

    private BigDecimal saldoBloqueado(Connection con, String numCuenta) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("SELECT saldo FROM cuenta WHERE numero_cuenta = ? FOR UPDATE")) {
            ps.setString(1, numCuenta);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Cuenta no encontrada: " + numCuenta + ".");
                return rs.getBigDecimal(1);
            }
        }
    }

    private BigDecimal montoBloqueado(Connection con, String idTrans) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT monto FROM transaccion WHERE id_transaccion = ? FOR UPDATE")) {
            ps.setString(1, idTrans);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Transacción no encontrada.");
                return rs.getBigDecimal(1);
            }
        }
    }

    private static BigDecimal dinero(double valor) {
        if (Double.isNaN(valor) || Double.isInfinite(valor)) {
            throw new IllegalArgumentException("El monto debe ser un número válido.");
        }
        return BigDecimal.valueOf(valor).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal validarMonto(double monto) {
        BigDecimal m = dinero(monto);
        if (m.signum() <= 0) {
            throw new IllegalArgumentException("El monto debe ser un número mayor que cero (mínimo S/. 0.01).");
        }
        return m;
    }

    private static LocalDate parseFecha(String f) {
        try {
            return LocalDate.parse(texto(f), FMT_FECHA);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Fecha inválida. Use el formato dd/MM/aaaa (ej. 24/11/2026).");
        }
    }

    private static String normalizarFecha(String f) {
        if (texto(f).isEmpty()) return LocalDate.now().format(FMT_FECHA);
        return parseFecha(f).format(FMT_FECHA);
    }

    private static String normalizarHora(String h) {
        if (texto(h).isEmpty()) return LocalTime.now().format(FMT_HORA);
        try {
            return LocalTime.parse(texto(h), FMT_HORA).format(FMT_HORA);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Hora inválida. Use el formato HH:mm (ej. 18:30).");
        }
    }

    private static String texto(String s) {
        return s == null ? "" : s.trim();
    }

    private static String formato(double valor) {
        return String.format(Locale.US, "%.2f", valor);
    }
}