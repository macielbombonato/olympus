import { Avatar, type AvatarProps } from '@mantine/core';
import { fileContentUrl } from '../api/core';

export function UserAvatar({
  name,
  fileId,
  ...rest
}: { name: string; fileId?: string | null } & Omit<AvatarProps, 'src' | 'name'>) {
  return <Avatar src={fileContentUrl(fileId)} name={name} color="initials" alt={name} {...rest} />;
}
