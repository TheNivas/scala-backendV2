# --- !Ups
CREATE TABLE roles(name text PRIMARY KEY);
CREATE TABLE permissions(name text PRIMARY KEY);
CREATE TABLE user_roles(user_id uuid REFERENCES users(id), role text REFERENCES roles(name),PRIMARY KEY(user_id,role));
CREATE TABLE role_permissions(role text REFERENCES roles(name), permission text REFERENCES permissions(name),PRIMARY KEY(role,permission));
INSERT INTO roles VALUES ('user'),('admin'),('operator'),('auditor');
INSERT INTO permissions VALUES ('roles.write'),('jobs.own'),('jobs.read.all'),('jobs.manage.all'),('profile.read');
INSERT INTO role_permissions VALUES ('user','jobs.own'),('user','profile.read'),('admin','roles.write'),
 ('admin','jobs.manage.all'),('operator','jobs.manage.all'),('auditor','jobs.read.all');
INSERT INTO user_roles SELECT id,'user' FROM users;
CREATE FUNCTION assign_role() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO user_roles VALUES(NEW.id,'user');;
 RETURN NEW;;
END;;
$$;
CREATE TRIGGER initial_role AFTER INSERT ON users FOR EACH ROW EXECUTE FUNCTION assign_role();
# --- !Downs
DROP TRIGGER initial_role ON users;
DROP FUNCTION assign_role();
DROP TABLE user_roles,role_permissions;
DROP TABLE roles,permissions;
