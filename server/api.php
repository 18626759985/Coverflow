<?php
require __DIR__ . '/config.php';

header('Access-Control-Allow-Origin: *');
header('Access-Control-Allow-Headers: Authorization, Content-Type');
header('Access-Control-Allow-Methods: GET, POST, OPTIONS');

if ($_SERVER['REQUEST_METHOD'] === 'OPTIONS') {
    http_response_code(204);
    exit;
}

function respond($status, $payload)
{
    http_response_code($status);
    header('Content-Type: application/json; charset=utf-8');
    echo json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

function fail($status, $message)
{
    respond($status, array('ok' => false, 'error' => $message));
}

function request_token()
{
    $header = '';
    if (isset($_SERVER['HTTP_AUTHORIZATION'])) {
        $header = $_SERVER['HTTP_AUTHORIZATION'];
    } elseif (isset($_SERVER['REDIRECT_HTTP_AUTHORIZATION'])) {
        $header = $_SERVER['REDIRECT_HTTP_AUTHORIZATION'];
    } elseif (function_exists('getallheaders')) {
        $headers = getallheaders();
        if (isset($headers['Authorization'])) {
            $header = $headers['Authorization'];
        }
    }
    if (stripos($header, 'Bearer ') === 0) {
        return trim(substr($header, 7));
    }
    if (isset($_GET['token'])) {
        return trim($_GET['token']);
    }
    return '';
}

function require_user()
{
    $token = request_token();
    if ($token === '') {
        fail(401, '登录已失效，请重新登录');
    }
    try {
        $pdo = db();
    } catch (Exception $e) {
        fail(500, $e->getMessage());
    }
    $stmt = $pdo->prepare(
        'SELECT u.id, u.username, u.nickname, t.expires_at'
        . ' FROM tokens t JOIN users u ON u.id = t.user_id'
        . ' WHERE t.token = ? LIMIT 1'
    );
    $stmt->execute(array($token));
    $user = $stmt->fetch();
    if (!$user || strtotime($user['expires_at']) < time()) {
        fail(401, '登录已失效，请重新登录');
    }
    return array($pdo, $user);
}

function issue_token($pdo, $userId)
{
    $token = bin2hex(random_bytes(32));
    $expires = date('Y-m-d H:i:s', time() + TOKEN_DAYS * 86400);
    $stmt = $pdo->prepare(
        'INSERT INTO tokens (token, user_id, expires_at, created_at) VALUES (?, ?, ?, NOW())'
    );
    $stmt->execute(array($token, $userId, $expires));
    return $token;
}

function body_json()
{
    $raw = file_get_contents('php://input');
    if ($raw === false || trim($raw) === '') {
        return array();
    }
    $data = json_decode($raw, true);
    if (!is_array($data)) {
        fail(400, '请求内容不是合法 JSON');
    }
    return $data;
}

$action = isset($_GET['action']) ? $_GET['action'] : '';
$method = $_SERVER['REQUEST_METHOD'];

try {
    if ($action === 'ping') {
        try {
            db()->query('SELECT 1');
        } catch (Exception $e) {
            fail(500, $e->getMessage());
        }
        respond(200, array(
            'ok' => true,
            'name' => SERVER_NAME,
            'version' => SERVER_VERSION,
            'time' => date('c'),
            'need_code' => INVITE_CODE !== '',
        ));
    }

    if ($action === 'register' && $method === 'POST') {
        $body = body_json();
        $username = isset($body['username']) ? trim($body['username']) : '';
        $password = isset($body['password']) ? (string) $body['password'] : '';
        $code = isset($body['code']) ? trim($body['code']) : '';
        if (strlen($username) < 3 || strlen($username) > 32) {
            fail(400, '用户名长度需要 3-32 个字符');
        }
        if (!preg_match('/^[A-Za-z0-9_\x{4e00}-\x{9fa5}]+$/u', $username)) {
            fail(400, '用户名只能包含中文、字母、数字和下划线');
        }
        if (strlen($password) < 6) {
            fail(400, '密码至少 6 位');
        }
        if (INVITE_CODE !== '' && $code !== INVITE_CODE) {
            fail(403, '邀请码错误');
        }
        $pdo = db();
        $stmt = $pdo->prepare('SELECT id FROM users WHERE username = ? LIMIT 1');
        $stmt->execute(array($username));
        if ($stmt->fetch()) {
            fail(409, '这个用户名已经注册过了');
        }
        $stmt = $pdo->prepare(
            'INSERT INTO users (username, password_hash, nickname, created_at)'
            . ' VALUES (?, ?, ?, NOW())'
        );
        $stmt->execute(array($username, password_hash($password, PASSWORD_DEFAULT), $username));
        $userId = (int) $pdo->lastInsertId();
        respond(200, array(
            'ok' => true,
            'token' => issue_token($pdo, $userId),
            'username' => $username,
            'nickname' => $username,
        ));
    }

    if ($action === 'login' && $method === 'POST') {
        $body = body_json();
        $username = isset($body['username']) ? trim($body['username']) : '';
        $password = isset($body['password']) ? (string) $body['password'] : '';
        $pdo = db();
        $stmt = $pdo->prepare('SELECT * FROM users WHERE username = ? LIMIT 1');
        $stmt->execute(array($username));
        $user = $stmt->fetch();
        if (!$user || !password_verify($password, $user['password_hash'])) {
            fail(401, '用户名或密码错误');
        }
        respond(200, array(
            'ok' => true,
            'token' => issue_token($pdo, (int) $user['id']),
            'username' => $user['username'],
            'nickname' => $user['nickname'],
        ));
    }

    if ($action === 'logout' && $method === 'POST') {
        $token = request_token();
        if ($token !== '') {
            $stmt = db()->prepare('DELETE FROM tokens WHERE token = ?');
            $stmt->execute(array($token));
        }
        respond(200, array('ok' => true));
    }

    if ($action === 'avatar' && $method === 'POST') {
        list($pdo, $user) = require_user();
        $data = file_get_contents('php://input');
        if ($data === false || strlen($data) === 0) fail(400, '头像内容为空');
        if (strlen($data) > 5 * 1024 * 1024) fail(400, '头像不能超过 5MB');
        $stmt = $pdo->prepare('UPDATE users SET avatar = ? WHERE id = ?');
        $stmt->bindValue(1, $data, PDO::PARAM_LOB);
        $stmt->bindValue(2, (int) $user['id'], PDO::PARAM_INT);
        $stmt->execute();
        respond(200, array('ok' => true));
    }

    if ($action === 'avatar_get' && $method === 'GET') {
        list($pdo, $user) = require_user();
        $stmt = $pdo->prepare('SELECT avatar FROM users WHERE id = ? LIMIT 1');
        $stmt->execute(array((int) $user['id']));
        $row = $stmt->fetch();
        if (!$row || $row['avatar'] === null || strlen($row['avatar']) === 0) {
            fail(404, '没有头像');
        }
        header('Content-Type: image/jpeg');
        header('Content-Length: ' . strlen($row['avatar']));
        echo $row['avatar'];
        exit;
    }

    if ($action === 'upload' && $method === 'POST') {
        list($pdo, $user) = require_user();
        $data = file_get_contents('php://input');
        if ($data === false || strlen($data) === 0) {
            fail(400, '备份内容为空');
        }
        $kind = isset($_GET['kind']) ? trim($_GET['kind']) : 'normal';
        if ($kind !== 'advanced') {
            $kind = 'normal';
        }
        $label = isset($_GET['label']) ? trim($_GET['label']) : '';
        if (strlen($label) > 255) {
            $label = substr($label, 0, 255);
        }
        $stmt = $pdo->prepare(
            'INSERT INTO backups (user_id, kind, label, size, data, created_at)'
            . ' VALUES (?, ?, ?, ?, ?, NOW())'
        );
        $stmt->bindValue(1, (int) $user['id'], PDO::PARAM_INT);
        $stmt->bindValue(2, $kind, PDO::PARAM_STR);
        $stmt->bindValue(3, $label, PDO::PARAM_STR);
        $stmt->bindValue(4, strlen($data), PDO::PARAM_INT);
        $stmt->bindValue(5, $data, PDO::PARAM_LOB);
        $stmt->execute();
        respond(200, array(
            'ok' => true,
            'id' => (int) $pdo->lastInsertId(),
            'size' => strlen($data),
            'created_at' => date('Y-m-d H:i:s'),
        ));
    }

    if ($action === 'list' && $method === 'GET') {
        list($pdo, $user) = require_user();
        $stmt = $pdo->prepare(
            'SELECT id, kind, label, size, created_at FROM backups'
            . ' WHERE user_id = ? ORDER BY id DESC'
        );
        $stmt->execute(array((int) $user['id']));
        respond(200, array('ok' => true, 'backups' => $stmt->fetchAll()));
    }

    if ($action === 'download' && $method === 'GET') {
        list($pdo, $user) = require_user();
        $id = isset($_GET['id']) ? (int) $_GET['id'] : 0;
        $stmt = $pdo->prepare(
            'SELECT kind, label, data FROM backups WHERE id = ? AND user_id = ? LIMIT 1'
        );
        $stmt->execute(array($id, (int) $user['id']));
        $row = $stmt->fetch();
        if (!$row) {
            fail(404, '备份不存在');
        }
        header('Content-Type: application/octet-stream');
        header('Content-Length: ' . strlen($row['data']));
        echo $row['data'];
        exit;
    }

    if ($action === 'delete' && $method === 'POST') {
        list($pdo, $user) = require_user();
        $body = body_json();
        $id = isset($body['id']) ? (int) $body['id'] : 0;
        $stmt = $pdo->prepare('DELETE FROM backups WHERE id = ? AND user_id = ?');
        $stmt->execute(array($id, (int) $user['id']));
        respond(200, array('ok' => true));
    }

    fail(404, '未知操作');
} catch (PDOException $e) {
    fail(500, $e->getMessage());
} catch (Exception $e) {
    fail(500, $e->getMessage());
}
