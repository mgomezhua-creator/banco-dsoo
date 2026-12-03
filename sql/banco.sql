-- =====================================================================
-- Laboratorio Final: DSOO (Lab F)  -  Base de datos "banco" (MySQL)
-- Docente: EDWAR ABRIL SAIRE PERALTA
-- Integrantes: MELANY YARITZA GOMEZ HUAMAN / KAROL ESTEFANY MAMANI CUBA
-- El script se puede ejecutar varias veces sin error: no duplica tablas ni usuarios.
-- =====================================================================

SET NAMES utf8mb4;   -- necesario para guardar bien la tilde de 'Depósito' en el ENUM
CREATE DATABASE IF NOT EXISTS banco CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE banco;

-- 1. Tabla de Usuarios (Control de acceso del Lab 03)
CREATE TABLE IF NOT EXISTS usuario (
    nombre_usuario VARCHAR(50) PRIMARY KEY,
    contrasena VARCHAR(100) NOT NULL,
    rol ENUM('CLIENTE', 'EMPLEADO', 'ADMINISTRADOR') NOT NULL,
    estado BOOLEAN NOT NULL DEFAULT TRUE
);

INSERT IGNORE INTO usuario (nombre_usuario, contrasena, rol, estado) VALUES
('admin', 'admin123', 'ADMINISTRADOR', TRUE),
('empleado', '1234', 'EMPLEADO', TRUE),
('cliente', '1234', 'CLIENTE', TRUE),
('cliente_inactivo', '1234', 'CLIENTE', FALSE);

-- 2. Tabla de Clientes
CREATE TABLE IF NOT EXISTS cliente (
    codigo_cliente VARCHAR(20) PRIMARY KEY,
    nombre VARCHAR(100) NOT NULL,
    dni VARCHAR(15) NOT NULL UNIQUE,
    direccion VARCHAR(150),
    telefono VARCHAR(20)
);

-- 3. Tabla de Empleados
CREATE TABLE IF NOT EXISTS empleado (
    codigo_empleado VARCHAR(20) PRIMARY KEY,
    cargo VARCHAR(60) NOT NULL,
    nombre VARCHAR(100) NOT NULL,
    dni VARCHAR(15) NOT NULL UNIQUE,
    direccion VARCHAR(150),
    telefono VARCHAR(20)
);

-- 4. Tabla de Cuentas (FK hacia cliente)
CREATE TABLE IF NOT EXISTS cuenta (
    numero_cuenta VARCHAR(30) PRIMARY KEY,
    tipo ENUM('Ahorro', 'Corriente') NOT NULL,
    saldo DECIMAL(12, 2) NOT NULL DEFAULT 0.00,
    dni_cliente VARCHAR(15) NOT NULL,
    CONSTRAINT fk_cuenta_cliente FOREIGN KEY (dni_cliente)
        REFERENCES cliente(dni) ON UPDATE CASCADE ON DELETE RESTRICT
);

-- 5. Tabla de Transacciones (FK hacia cuenta y empleado)
CREATE TABLE IF NOT EXISTS transaccion (
    id_transaccion VARCHAR(20) PRIMARY KEY,
    numero_cuenta VARCHAR(30) NOT NULL,
    tipo ENUM('Depósito', 'Retiro') NOT NULL,
    monto DECIMAL(12, 2) NOT NULL,
    fecha VARCHAR(15) NOT NULL,
    hora VARCHAR(10) NOT NULL,
    codigo_empleado VARCHAR(20) NULL,
    CONSTRAINT fk_trans_cuenta FOREIGN KEY (numero_cuenta)
        REFERENCES cuenta(numero_cuenta) ON UPDATE CASCADE ON DELETE CASCADE,
    CONSTRAINT fk_trans_empleado FOREIGN KEY (codigo_empleado)
        REFERENCES empleado(codigo_empleado) ON UPDATE CASCADE ON DELETE SET NULL
);