-- CoverFlazw 账号服务器数据库结构
-- 如果 config.php 有 CREATE DATABASE 权限，访问 api.php 会自动建库建表；
-- 没有权限时，在 phpMyAdmin 里先创建 coverflow 库，再导入本文件。

CREATE DATABASE IF NOT EXISTS `coverflow`
  CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE `coverflow`;

CREATE TABLE IF NOT EXISTS `users` (
  `id` INT UNSIGNED NOT NULL AUTO_INCREMENT,
  `username` VARCHAR(64) NOT NULL,
  `password_hash` VARCHAR(255) NOT NULL,
  `nickname` VARCHAR(64) NOT NULL,
  `avatar` LONGBLOB NULL,
  `created_at` DATETIME NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `tokens` (
  `token` CHAR(64) NOT NULL,
  `user_id` INT UNSIGNED NOT NULL,
  `expires_at` DATETIME NOT NULL,
  `created_at` DATETIME NOT NULL,
  PRIMARY KEY (`token`),
  KEY `idx_tokens_user` (`user_id`),
  KEY `idx_tokens_expires` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `backups` (
  `id` INT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id` INT UNSIGNED NOT NULL,
  `kind` VARCHAR(16) NOT NULL,
  `label` VARCHAR(255) NOT NULL,
  `size` BIGINT UNSIGNED NOT NULL,
  `data` LONGBLOB NOT NULL,
  `created_at` DATETIME NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_backups_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
