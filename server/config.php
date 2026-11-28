<?php
/**
 * CoverFlazw 自建账号服务器配置。
 *
 * 默认值对应 KSWeb 自带的 MySQL（通常是 root / 空密码）。
 * 如果修改过数据库密码，只需要改这里的 DB_USER / DB_PASS。
 */

define('DB_HOST', '127.0.0.1');
define('DB_PORT', '3306');
define('DB_NAME', 'coverflow');
define('DB_USER', 'root');
define('DB_PASS', '');

/** 留空表示注册不需要邀请码；填写后 App 会显示邀请码输入框。 */
define('INVITE_CODE', '');

define('SERVER_NAME', 'CoverFlazw Account');
define('SERVER_VERSION', '1.0.0');
define('TOKEN_DAYS', 30);

function db()
{
    static $pdo = null;
    if ($pdo !== null) {
        return $pdo;
    }
    $options = array(
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES => false,
    );
    $dbName = str_replace('`', '', DB_NAME);
    try {
        // 先尝试直接连接已有数据库；不存在时再自动建库，避免已有库用户没有 CREATE 权限时误报。
        try {
            $pdo = new PDO(
                'mysql:host=' . DB_HOST . ';port=' . DB_PORT . ';dbname=' . $dbName
                    . ';charset=utf8mb4',
                DB_USER,
                DB_PASS,
                $options
            );
        } catch (PDOException $missing) {
            if ((int) $missing->getCode() !== 1049) {
                throw $missing;
            }
            $server = new PDO(
                'mysql:host=' . DB_HOST . ';port=' . DB_PORT . ';charset=utf8mb4',
                DB_USER,
                DB_PASS,
                $options
            );
            $server->exec('CREATE DATABASE IF NOT EXISTS `' . $dbName
                . '` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci');
            $pdo = new PDO(
                'mysql:host=' . DB_HOST . ';port=' . DB_PORT . ';dbname=' . $dbName
                    . ';charset=utf8mb4',
                DB_USER,
                DB_PASS,
                $options
            );
        }
    } catch (PDOException $e) {
        throw new PDOException(
            '数据库连接失败，请检查 config.php 里的库名与账号密码：' . $e->getMessage(),
            (int) $e->getCode()
        );
    }

    $pdo->exec(
        'CREATE TABLE IF NOT EXISTS users ('
        . 'id INT UNSIGNED NOT NULL AUTO_INCREMENT,'
        . 'username VARCHAR(64) NOT NULL,'
        . 'password_hash VARCHAR(255) NOT NULL,'
        . 'nickname VARCHAR(64) NOT NULL,'
        . 'avatar LONGBLOB NULL,'
        . 'created_at DATETIME NOT NULL,'
        . 'PRIMARY KEY (id),'
        . 'UNIQUE KEY uniq_username (username)'
        . ') ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci'
    );
    try {
        $pdo->exec('ALTER TABLE users ADD COLUMN avatar LONGBLOB NULL');
    } catch (PDOException $ignored) {
        // 旧库已经存在 avatar 列时会报重复列，忽略即可。
    }
    $pdo->exec(
        'CREATE TABLE IF NOT EXISTS tokens ('
        . 'token CHAR(64) NOT NULL,'
        . 'user_id INT UNSIGNED NOT NULL,'
        . 'expires_at DATETIME NOT NULL,'
        . 'created_at DATETIME NOT NULL,'
        . 'PRIMARY KEY (token),'
        . 'KEY idx_tokens_user (user_id),'
        . 'KEY idx_tokens_expires (expires_at)'
        . ') ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci'
    );
    $pdo->exec(
        'CREATE TABLE IF NOT EXISTS backups ('
        . 'id INT UNSIGNED NOT NULL AUTO_INCREMENT,'
        . 'user_id INT UNSIGNED NOT NULL,'
        . 'kind VARCHAR(16) NOT NULL,'
        . 'label VARCHAR(255) NOT NULL,'
        . 'size BIGINT UNSIGNED NOT NULL,'
        . 'data LONGBLOB NOT NULL,'
        . 'created_at DATETIME NOT NULL,'
        . 'PRIMARY KEY (id),'
        . 'KEY idx_backups_user (user_id)'
        . ') ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci'
    );
    return $pdo;
}
