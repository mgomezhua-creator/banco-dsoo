

//Clase de conexion a MySQL mediante JDBC.
//Requisito: mysql-connector-j-x.x.x.jar en lib/ y agregado al proyecto.

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class ConexionBD {

    private static final String URL =
            "jdbc:mysql://localhost:3306/banco?useSSL=false&allowPublicKeyRetrieval=true"
            + "&serverTimezone=UTC&characterEncoding=UTF-8";
    private static final String USUARIO = "root";
    private static final String CLAVE = "";        // XAMPP: vacia. Si su MySQL tiene clave, escribirla aqui.

    private ConexionBD() { }

    public static Connection getConnection() throws SQLException {
        return DriverManager.getConnection(URL, USUARIO, CLAVE);
    }
}